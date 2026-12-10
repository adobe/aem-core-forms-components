import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createPublicKey, verify } from 'node:crypto';
import { createVerifier } from '../verifier.js';

const SECRET = 'test-secret';

async function start(opts = {}) {
    const v = createVerifier({ clientSecret: SECRET, audiences: ['aem-forms-demo'], publicUrl: 'http://x', ...opts });
    const srv = v.server();
    await new Promise((r) => srv.listen(0, '127.0.0.1', r));
    const base = `http://127.0.0.1:${srv.address().port}`;
    return { v, srv, base };
}

const auth = { Authorization: `Bearer ${SECRET}`, 'Content-Type': 'application/json' };
const body = (over = {}) => JSON.stringify({
    requestId: 'ch_1', audience: 'aem-forms-demo', subject: 'patient',
    requester: { formId: 'f', title: 'Claim', owner: 'Acme' },
    claims: [{ fieldId: 'patientDob', claim: 'birthDate', label: 'Patient DOB' }],
    expiresAt: Date.now() + 60000, ...over
});

const FORM = { 'Content-Type': 'application/x-www-form-urlencoded' };

async function signIn(base, token, password = 'demo1234') {
    const page = await (await fetch(`${base}/approve/${token}`)).text();
    const csrf = page.match(/name="csrf" value="([^"]+)"/)[1];
    const res = await fetch(`${base}/login/${token}`, {
        method: 'POST', headers: FORM, redirect: 'manual',
        body: new URLSearchParams({ csrf, username: 'aarav', password })
    });
    return { res, cookie: (res.headers.get('set-cookie') || '').split(';')[0] };
}

test('full flow produces an ES256 result verifiable with the published key', async () => {
    const { srv, base } = await start();
    try {
        const created = await (await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body() })).json();
        const token = created.consentUrl.split('/approve/')[1];
        const { res: login, cookie } = await signIn(base, token);
        assert.equal(login.status, 303);
        const page = await (await fetch(`${base}/approve/${token}`, { headers: { cookie } })).text();
        const csrf = page.match(/name="csrf" value="([^"]+)"/)[1];

        let r = await (await fetch(`${base}/requests/${created.verifierRequestId}/result`, { headers: auth })).json();
        assert.equal(r.state, 'pending');

        const post = await fetch(`${base}/approve/${token}`, {
            method: 'POST', headers: { ...FORM, cookie },
            body: new URLSearchParams({ csrf, decision: 'approve', personId: 'm-1002' })
        });
        assert.equal(post.status, 200);

        r = await (await fetch(`${base}/requests/${created.verifierRequestId}/result`, { headers: auth })).json();
        assert.equal(r.state, 'done');
        const disc = await (await fetch(`${base}/.well-known/verifier.json`)).json();
        const key = createPublicKey({ key: Buffer.from(disc.publicKey.key, 'base64'), format: 'der', type: 'spki' });
        const bytes = Buffer.from(r.result.payload, 'base64url');
        assert.ok(verify('sha256', bytes, key, Buffer.from(r.result.signature, 'base64url')));
        const payload = JSON.parse(bytes.toString('utf8'));
        assert.equal(payload.requestId, 'ch_1');
        assert.deepEqual(payload.claims.patientDob, { claim: 'birthDate', status: 'found', value: '1958-03-14' });

        // single use
        const again = await fetch(`${base}/approve/${token}`);
        assert.equal(again.status, 410);
    } finally {
        srv.close();
    }
});

test('rejects missing client secret, unknown audience and unsupported claim', async () => {
    const { srv, base } = await start();
    try {
        assert.equal((await fetch(`${base}/requests`, { method: 'POST', body: body() })).status, 401);
        const a = await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body({ audience: 'evil' }) });
        assert.equal((await a.json()).error.code, 'UNKNOWN_AUDIENCE');
        const c = await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body({ claims: [{ fieldId: 'x', claim: 'ssn', label: 'x' }] }) });
        assert.equal((await c.json()).error.code, 'CLAIM_NOT_SUPPORTED');
    } finally {
        srv.close();
    }
});

test('consent POST with wrong csrf is refused', async () => {
    const { srv, base } = await start();
    try {
        const created = await (await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body() })).json();
        const token = created.consentUrl.split('/approve/')[1];
        const { cookie } = await signIn(base, token);
        const post = await fetch(`${base}/approve/${token}`, {
            method: 'POST', headers: { ...FORM, cookie },
            body: new URLSearchParams({ csrf: 'nope', decision: 'approve', personId: 'm-1002' })
        });
        assert.equal(post.status, 403);
    } finally {
        srv.close();
    }
});

test('consent requires sign-in; wrong password is refused', async () => {
    const { srv, base } = await start();
    try {
        const created = await (await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body() })).json();
        const token = created.consentUrl.split('/approve/')[1];
        assert.match(await (await fetch(`${base}/approve/${token}`)).text(), /Sign in/);
        const { res } = await signIn(base, token, 'wrong');
        assert.equal(res.status, 401);
    } finally {
        srv.close();
    }
});

test('approve redirects to an allowed return origin only', async () => {
    const { srv, base } = await start({ returnOrigins: ['http://aem.test'] });
    try {
        for (const [returnUrl, expected] of [['http://aem.test/form.html', 303], ['http://evil.test/x', 200]]) {
            const created = await (await fetch(`${base}/requests`, { method: 'POST', headers: auth, body: body({ returnUrl }) })).json();
            const token = created.consentUrl.split('/approve/')[1];
            const { cookie } = await signIn(base, token);
            const csrf = (await (await fetch(`${base}/approve/${token}`, { headers: { cookie } })).text()).match(/name="csrf" value="([^"]+)"/)[1];
            const post = await fetch(`${base}/approve/${token}`, {
                method: 'POST', headers: { ...FORM, cookie }, redirect: 'manual',
                body: new URLSearchParams({ csrf, decision: 'approve', personId: 'm-1002' })
            });
            assert.equal(post.status, expected);
            if (expected === 303) assert.equal(post.headers.get('location'), 'http://aem.test/form.html?fdv=approved');
        }
    } finally {
        srv.close();
    }
});
