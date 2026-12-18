const { setTimeout: sleep } = require('node:timers/promises');

function selectTrigger(context) {
    const { eventName, payload, ref, sha, repo } = context;
    if (eventName === 'workflow_dispatch' && payload.inputs?.pr_number?.trim()) {
        const pullNumber = payload.inputs.pr_number.trim();
        if (!/^[1-9]\d*$/.test(pullNumber) || !Number.isSafeInteger(Number(pullNumber))) {
            throw new Error('Enter a positive integer PR number, or leave it blank to build the selected ref.');
        }
        return { pullNumber: Number(pullNumber) };
    }
    if (eventName === 'pull_request' || eventName === 'pull_request_target') {
        const pr = payload.pull_request;
        if (!['opened', 'reopened', 'synchronize', 'ready_for_review'].includes(payload.action)
            || pr.state !== 'open' || pr.draft || !pr.head.repo) {
            return null;
        }
        const fork = pr.head.repo.full_name !== `${repo.owner}/${repo.repo}`;
        if (fork !== (eventName === 'pull_request_target')) {
            return null;
        }
        return {
            parameters: { branch: fork ? `pull/${payload.number}/head` : pr.head.ref },
            revision: pr.head.sha,
            pullNumber: payload.number
        };
    }

    if (eventName !== 'push' && eventName !== 'workflow_dispatch') {
        return null;
    }
    if (payload.deleted) {
        return null;
    }
    if (ref.startsWith('refs/heads/')) {
        const branch = ref.slice('refs/heads/'.length);
        if (eventName === 'workflow_dispatch' || ['master', 'dev', 'release/650'].includes(branch)) {
            return { parameters: { branch }, revision: sha };
        }
    } else if (ref.startsWith('refs/tags/')) {
        const tag = ref.slice('refs/tags/'.length);
        const releaseTag = /^core-forms-components-reactor-\d+\.\d+\.\d+(?:-[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)*)?$/.test(tag)
            && !/-SNAPSHOT$/i.test(tag);
        if (eventName === 'workflow_dispatch' || releaseTag) {
            return { parameters: { tag }, revision: sha };
        }
    }
    return null;
}

async function triggerCircleCi(context, dependencies) {
    let trigger = selectTrigger(context);
    if (!trigger) {
        return { skipped: 'CircleCI skipped by event policy.' };
    }
    const { token, github, fetch: request = fetch, sleep: wait = sleep } = dependencies;
    if (!token) {
        throw new Error('Set the CIRCLECI_TOKEN GitHub Actions secret to a CircleCI personal API token.');
    }
    if (trigger.pullNumber) {
        const { data: pr } = await github.rest.pulls.get({
            ...context.repo,
            pull_number: trigger.pullNumber
        });
        if (context.eventName === 'workflow_dispatch') {
            if (pr.state !== 'open' || !pr.head.repo) {
                throw new Error('Manual PR builds require an open PR with an available head repository.');
            }
            const fork = pr.head.repo.full_name !== `${context.repo.owner}/${context.repo.repo}`;
            trigger = {
                ...trigger,
                parameters: { branch: fork ? `pull/${trigger.pullNumber}/head` : pr.head.ref },
                revision: pr.head.sha
            };
        } else if (pr.state !== 'open' || pr.draft || pr.head.sha !== trigger.revision) {
            return { skipped: 'CircleCI skipped because the PR changed since this event.' };
        }
    }

    const base = 'https://circleci.com/api/v2';
    const project = `gh/${context.repo.owner}/${context.repo.repo}`;
    async function api(path, body) {
        const method = body ? 'POST' : 'GET';
        const response = await request(`${base}/${path}`, {
            method,
            headers: { 'Circle-Token': token, 'Content-Type': 'application/json' },
            ...(body ? { body: JSON.stringify(body) } : {}),
            signal: AbortSignal.timeout(30000)
        });
        if (!response.ok) {
            const error = new Error(`CircleCI ${method} failed: ${response.status} ${response.statusText} (${path})`);
            error.status = response.status;
            throw error;
        }
        return response.json();
    }

    const pipeline = await api(`project/${project}/pipeline`, trigger.parameters);
    if (!pipeline.id || !pipeline.number) {
        throw new Error('CircleCI did not return a pipeline ID and number.');
    }
    const pipelineUrl = `https://app.circleci.com/pipelines/github/${context.repo.owner}/${context.repo.repo}/${pipeline.number}`;
    for (let attempt = 0; attempt < 12; attempt++) {
        try {
            const details = await api(`pipeline/${pipeline.id}`);
            if (details.state === 'errored' || details.errors?.length) {
                throw new Error(`CircleCI pipeline configuration failed: ${pipelineUrl}`);
            }
            if (details.vcs?.revision) {
                if (details.vcs.revision !== trigger.revision) {
                    throw new Error(`CircleCI selected a different revision; expected ${trigger.revision}: ${pipelineUrl}`);
                }
                const workflows = await api(`pipeline/${pipeline.id}/workflow`);
                if (workflows.items?.length) {
                    return {
                        pipelineUrl,
                        workflowUrls: workflows.items.map(workflow =>
                            `https://app.circleci.com/pipelines/workflows/${workflow.id}`)
                    };
                }
            }
        } catch (error) {
            if (error.status !== 404) {
                throw error;
            }
            console.warn(`${error.message}; waiting for the new pipeline to become visible.`);
        }
        await wait(5000);
    }
    throw new Error(`No CircleCI workflows started for the requested commit: ${pipelineUrl}`);
}

module.exports = { selectTrigger, triggerCircleCi };
