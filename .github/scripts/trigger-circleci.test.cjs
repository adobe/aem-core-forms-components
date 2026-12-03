const assert = require('node:assert/strict');
const { test } = require('node:test');
const { selectTrigger, triggerCircleCi } = require('./trigger-circleci.cjs');

function context(eventName = 'pull_request', overrides = {}) {
    return {
        eventName,
        repo: { owner: 'adobe', repo: 'aem-core-forms-components' },
        ref: 'refs/pull/42/merge',
        sha: 'merge-sha',
        payload: {
            action: 'opened',
            number: 42,
            pull_request: {
                state: 'open',
                draft: false,
                head: {
                    ref: 'feature',
                    sha: 'head-sha',
                    repo: { full_name: 'adobe/aem-core-forms-components' }
                }
            }
        },
        ...overrides
    };
}

for (const action of ['opened', 'reopened', 'synchronize', 'ready_for_review']) {
    test(`triggers a ready PR on ${action} using its head, not its merge commit`, () => {
        const event = context();
        event.payload.action = action;
        assert.deepEqual(selectTrigger(event), {
            parameters: { branch: 'feature' },
            revision: 'head-sha',
            pullNumber: 42
        });
    });
}

for (const action of ['opened', 'synchronize']) {
    test(`skips a draft PR on ${action}`, () => {
        const event = context();
        event.payload.action = action;
        event.payload.pull_request.draft = true;
        assert.equal(selectTrigger(event), null);
    });
}

test('only the trusted target event handles forks', () => {
    const event = context();
    event.payload.pull_request.head.repo.full_name = 'contributor/fork';
    assert.equal(selectTrigger(event), null);
    event.eventName = 'pull_request_target';
    assert.equal(selectTrigger(event).parameters.branch, 'pull/42/head');
    event.payload.pull_request.head.repo.full_name = 'adobe/aem-core-forms-components';
    assert.equal(selectTrigger(event), null);
});

for (const branch of ['master', 'release/650', 'feature', 'release/other']) {
    test(`push policy for ${branch}`, () => {
        const event = context('push', { ref: `refs/heads/${branch}`, sha: 'push-sha', payload: {} });
        const trigger = selectTrigger(event);
        assert.equal(Boolean(trigger), ['master', 'release/650'].includes(branch));
        if (trigger) {
            assert.deepEqual(trigger.parameters, { branch });
        }
    });
}

test('only final release tags trigger automatically and use a tag API parameter', () => {
    const event = context('push', {
        ref: 'refs/tags/core-forms-components-reactor-3.1.0',
        sha: 'tag-sha',
        payload: {}
    });
    assert.deepEqual(selectTrigger(event), {
        parameters: { tag: 'core-forms-components-reactor-3.1.0' },
        revision: 'tag-sha'
    });
    for (const tag of ['other', 'core-forms-components-reactor-3.1.0-SNAPSHOT']) {
        event.ref = `refs/tags/${tag}`;
        assert.equal(selectTrigger(event), null);
    }
    event.payload.deleted = true;
    assert.equal(selectTrigger(event), null);
});

test('manual runs allow feature branches without consulting PR draft state', () => {
    const event = context('workflow_dispatch', { ref: 'refs/heads/feature', sha: 'head-sha' });
    event.payload.pull_request.draft = true;
    assert.deepEqual(selectTrigger(event).parameters, { branch: 'feature' });
});

function dependencies(event, overrides = {}) {
    const requests = [];
    return {
        token: 'test-token',
        requests,
        github: {
            rest: {
                pulls: {
                    get: async () => ({ data: event.payload.pull_request })
                }
            }
        },
        sleep: async () => {},
        fetch: async (url, options) => {
            requests.push({ url, options });
            let body = { id: 'pipeline-id', number: 123 };
            if (url.endsWith('/pipeline/pipeline-id')) {
                body = { state: 'created', vcs: { revision: selectTrigger(event).revision } };
            } else if (url.endsWith('/workflow')) {
                body = { items: [{ id: 'workflow-id' }] };
            }
            return { ok: true, json: async () => body };
        },
        ...overrides
    };
}

test('submits the authenticated branch request and verifies revision and workflow creation', async () => {
    const event = context();
    const deps = dependencies(event);
    const result = await triggerCircleCi(event, deps);
    assert.equal(deps.requests[0].url,
        'https://circleci.com/api/v2/project/gh/adobe/aem-core-forms-components/pipeline');
    assert.equal(deps.requests[0].options.headers['Circle-Token'], 'test-token');
    assert.equal(deps.requests[0].options.method, 'POST');
    assert.deepEqual(JSON.parse(deps.requests[0].options.body), { branch: 'feature' });
    assert.match(result.pipelineUrl, /\/123$/);
    assert.deepEqual(result.workflowUrls, ['https://app.circleci.com/pipelines/workflows/workflow-id']);
});

test('draft events never require a token or contact CircleCI', async () => {
    const event = context();
    event.payload.pull_request.draft = true;
    assert.match((await triggerCircleCi(event, {
        fetch: () => assert.fail('Unexpected CircleCI request')
    })).skipped, /event policy/);
});

test('fails explicitly when the secret is missing', async () => {
    await assert.rejects(triggerCircleCi(context(), {}), /CIRCLECI_TOKEN/);
});

test('does not build stale, closed, or newly drafted PR revisions', async () => {
    for (const change of [{ draft: true }, { state: 'closed' }, { head: { sha: 'newer-sha' } }]) {
        const event = context();
        const deps = dependencies(event);
        deps.github.rest.pulls.get = async () => ({
            data: { ...event.payload.pull_request, ...change }
        });
        assert.match((await triggerCircleCi(event, deps)).skipped, /changed/);
        assert.equal(deps.requests.length, 0);
    }
});

test('surfaces HTTP authentication failures without printing credentials', async () => {
    const event = context();
    const deps = dependencies(event, {
        fetch: async () => ({ ok: false, status: 401, statusText: 'Unauthorized' })
    });
    await assert.rejects(triggerCircleCi(event, deps), /CircleCI POST failed: 401 Unauthorized/);
});

test('does not report success for a pipeline running the wrong commit', async () => {
    const event = context();
    const deps = dependencies(event);
    const request = deps.fetch;
    deps.fetch = async (url, options) => url.endsWith('/pipeline/pipeline-id')
        ? { ok: true, json: async () => ({ vcs: { revision: 'wrong-sha' } }) }
        : request(url, options);
    await assert.rejects(triggerCircleCi(event, deps), /different revision/);
});

test('does not report success for invalid CircleCI configuration', async () => {
    const event = context();
    const deps = dependencies(event);
    const request = deps.fetch;
    deps.fetch = async (url, options) => url.endsWith('/pipeline/pipeline-id')
        ? { ok: true, json: async () => ({ state: 'errored', errors: [{ type: 'config' }] }) }
        : request(url, options);
    await assert.rejects(triggerCircleCi(event, deps), /configuration/);
});

test('does not report success when the API accepts a pipeline but starts no workflows', async () => {
    const event = context();
    const deps = dependencies(event);
    const request = deps.fetch;
    deps.fetch = async (url, options) => url.endsWith('/workflow')
        ? { ok: true, json: async () => ({ items: [] }) }
        : request(url, options);
    await assert.rejects(triggerCircleCi(event, deps), /No CircleCI workflows/);
});

test('retries workflow visibility delays without submitting a duplicate pipeline', async () => {
    const event = context();
    const deps = dependencies(event);
    const request = deps.fetch;
    let workflowRequests = 0;
    deps.fetch = async (url, options) => {
        if (url.endsWith('/workflow') && workflowRequests++ === 0) {
            return { ok: false, status: 404, statusText: 'Not Found' };
        }
        return request(url, options);
    };
    const result = await triggerCircleCi(event, deps);
    assert.match(result.pipelineUrl, /\/123$/);
    assert.equal(workflowRequests, 2);
    assert.equal(deps.requests.filter(({ options }) => options.method === 'POST').length, 1);
});
