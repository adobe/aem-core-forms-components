const assert = require('node:assert/strict');
const { test } = require('node:test');
const { selectTrigger, triggerCircleCi } = require('./trigger-circleci.cjs');

function pullRequestContext() {
    return {
        eventName: 'pull_request',
        repo: { owner: 'adobe', repo: 'aem-core-forms-components' },
        ref: 'refs/pull/2054/merge',
        sha: 'merge-sha',
        payload: {
            action: 'synchronize',
            number: 2054,
            pull_request: {
                state: 'open',
                draft: false,
                head: {
                    ref: 'feature',
                    sha: 'pr-head-sha',
                    repo: { full_name: 'adobe/aem-core-forms-components' }
                }
            }
        }
    };
}

function mockDependencies(pr, revision = pr.head.sha) {
    const requests = [];
    return {
        requests,
        token: 'test-token',
        github: { rest: { pulls: { get: async () => ({ data: pr }) } } },
        fetch: async (url, options) => {
            requests.push({ url, ...options });
            let data;
            if (options.method === 'POST' && url.endsWith('/pipeline')) {
                data = { id: 'pipeline-id', number: 42 };
            } else if (options.method === 'GET' && url.endsWith('/pipeline/pipeline-id')) {
                data = { state: 'created', vcs: { revision } };
            } else if (options.method === 'GET' && url.endsWith('/pipeline/pipeline-id/workflow')) {
                data = { items: [{ id: 'workflow-id' }] };
            } else {
                throw new Error(`Unexpected request: ${options.method} ${url}`);
            }
            return { ok: true, json: async () => data };
        }
    };
}

test('a same-repository PR event builds and verifies the PR head, not its merge commit', async () => {
    const context = pullRequestContext();
    const dependencies = mockDependencies(context.payload.pull_request);

    const result = await triggerCircleCi(context, dependencies);

    assert.deepEqual(JSON.parse(dependencies.requests[0].body), { branch: 'feature' });
    assert.equal(dependencies.requests.length, 3);
    assert.equal(result.pipelineUrl, 'https://app.circleci.com/pipelines/github/adobe/aem-core-forms-components/42');
    assert.deepEqual(result.workflowUrls, ['https://app.circleci.com/pipelines/workflows/workflow-id']);
});

test('pushes to dev trigger CI but unrelated branches and deleted refs do not', () => {
    const context = { ...pullRequestContext(), eventName: 'push', ref: 'refs/heads/dev', sha: 'dev-sha', payload: {} };

    assert.deepEqual(selectTrigger(context), { parameters: { branch: 'dev' }, revision: 'dev-sha' });
    assert.equal(selectTrigger({ ...context, ref: 'refs/heads/feature' }), null);
    assert.equal(selectTrigger({ ...context, payload: { deleted: true } }), null);
});

test('automatic PR events skip drafts, fork code, and unavailable head repositories', () => {
    for (const change of ['draft', 'fork', 'deleted']) {
        const context = pullRequestContext();
        if (change === 'draft') {
            context.payload.pull_request.draft = true;
        } else if (change === 'fork') {
            context.payload.pull_request.head.repo.full_name = 'contributor/fork';
        } else {
            context.payload.pull_request.head.repo = null;
        }
        assert.equal(selectTrigger(context), null);
    }
});

test('manual PR dispatch still supports a draft fork using its current head', async () => {
    const context = pullRequestContext();
    const pr = context.payload.pull_request;
    pr.draft = true;
    pr.head.repo.full_name = 'contributor/fork';
    const dependencies = mockDependencies(pr);
    context.eventName = 'workflow_dispatch';
    context.payload = { inputs: { pr_number: '2054' } };

    await triggerCircleCi(context, dependencies);

    assert.deepEqual(JSON.parse(dependencies.requests[0].body), { branch: 'pull/2054/head' });
});

test('a superseded PR event does not create a pipeline', async () => {
    const context = pullRequestContext();
    const pr = context.payload.pull_request;
    const dependencies = mockDependencies({ ...pr, head: { ...pr.head, sha: 'newer-head-sha' } });

    const result = await triggerCircleCi(context, dependencies);

    assert.match(result.skipped, /PR changed/);
    assert.equal(dependencies.requests.length, 0);
});

test('a pipeline for the wrong revision fails rather than reporting CI as started', async () => {
    const context = pullRequestContext();
    const dependencies = mockDependencies(context.payload.pull_request, 'wrong-head-sha');

    await assert.rejects(triggerCircleCi(context, dependencies), /selected a different revision/);
    assert.equal(dependencies.requests.filter(request => request.method === 'POST').length, 1);
});
