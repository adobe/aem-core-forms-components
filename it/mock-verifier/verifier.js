// Mock "DigiLocker-like" verifier for the agent-verified-fields demo.
//
// Holds synthetic records, shows a consent page to the user and produces an
// ES256 (ECDSA P-256 / SHA-256) signed result. AEM pulls the result
// server-to-server and checks the signature itself, so the browser and the
// AI agent never carry verified values.
//
// Demo only: in-memory state, keys generated at start, shared client secret.
// Production would use mTLS / OAuth client credentials and a KMS-held key.
import http from 'node:http';
import { generateKeyPairSync, sign, randomBytes, createHash, timingSafeEqual } from 'node:crypto';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const CHALLENGE_TTL_MS = 15 * 60 * 1000;
const SESSION_TTL_MS = 8 * 60 * 60 * 1000;
const SSO_COOKIE = 'acme_sso';
const MAX_BODY = 8 * 1024;

export function createVerifier(opts = {}) {
    const {
        issuer = process.env.VERIFIER_ISSUER || 'acme-health-records',
        publicUrl = process.env.VERIFIER_PUBLIC_URL || 'http://localhost:4100',
        clientSecret = process.env.VERIFIER_CLIENT_SECRET || 'demo-client-secret',
        audiences = (process.env.VERIFIER_AUDIENCES || 'aem-forms-demo').split(','),
        records = JSON.parse(readFileSync(path.join(HERE, 'data', 'records.json'), 'utf8')),
        returnOrigins = (process.env.VERIFIER_RETURN_ORIGINS || 'http://localhost:4502').split(','),
        now = () => Date.now()
    } = opts;
    const sessions = new Map(); // sso session id -> { accountId, expiresAt }
    const formAction = ["'self'", ...returnOrigins].join(' ');

    const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
    const spki = publicKey.export({ format: 'der', type: 'spki' }).toString('base64');
    const byToken = new Map(); // consent token -> request
    const byId = new Map(); // verifier request id -> request
    const log = (event, data = {}) => console.log(JSON.stringify({ ts: new Date(now()).toISOString(), svc: 'mock-verifier', event, ...data }));

    function signResult(payload) {
        const bytes = Buffer.from(JSON.stringify(payload), 'utf8');
        return {
            alg: 'ES256',
            payload: bytes.toString('base64url'),
            signature: sign('sha256', bytes, { key: privateKey, dsaEncoding: 'der' }).toString('base64url')
        };
    }

    function authorized(req) {
        const h = req.headers.authorization || '';
        return h.startsWith('Bearer ') && safeEqual(h.slice(7), clientSecret);
    }

    function discovery() {
        return {
            issuer,
            displayName: 'Acme Health member and billing records (mock)',
            kind: 'mock-api',
            subjects: ['patient'],
            claims: records.claims,
            publicKey: { alg: 'ES256', format: 'spki-der-base64', key: spki },
            endpoints: {
                requests: `${publicUrl}/requests`,
                result: `${publicUrl}/requests/{id}/result`
            },
            demoOnly: true
        };
    }

    function createRequest(body) {
        const err = validateRequest(body, records, audiences);
        if (err) return { status: 400, json: { error: { code: err } } };
        const token = newId();
        const id = newId('vr_');
        const r = {
            ...body, id, token, csrf: newId(), state: 'pending', result: null,
            expiresAt: Math.min(Number(body.expiresAt) || Infinity, now() + CHALLENGE_TTL_MS)
        };
        byToken.set(token, r);
        byId.set(id, r);
        log('request_created', { claims: body.claims.length });
        return { status: 201, json: { verifierRequestId: id, consentUrl: `${publicUrl}/approve/${token}`, expiresAt: r.expiresAt } };
    }

    function getResult(id) {
        const r = byId.get(id);
        if (!r) return { status: 404, json: { error: { code: 'UNKNOWN_REQUEST' } } };
        if (r.state === 'pending') {
            if (now() > r.expiresAt) return { status: 200, json: { state: 'expired' } };
            return { status: 200, json: { state: 'pending' } };
        }
        return { status: 200, json: { state: 'done', result: r.result } };
    }

    function session(req) {
        const sid = cookie(req, SSO_COOKIE);
        const s = sid && sessions.get(sid);
        if (!s || now() > s.expiresAt) return null;
        return s;
    }

    function loginPage(r, error) {
        return {
            status: error ? 401 : 200,
            html: page('Sign in to Acme Health', `
      <p><strong>${esc(r.requester.owner)}</strong> wants to fill <strong>${esc(r.requester.title)}</strong> with details from your Acme Health records.</p>
      ${error ? '<p class="err">Wrong username or password.</p>' : ''}
      <form method="post" action="/login/${esc(r.token)}">
        <input type="hidden" name="csrf" value="${esc(r.csrf)}">
        <label class="opt">Username <input name="username" autocomplete="username" required></label>
        <label class="opt">Password <input name="password" type="password" autocomplete="current-password" required></label>
        <div class="row"><button class="primary">Sign in</button></div>
      </form>
      <p class="muted">Only you can sign in here. An AI assistant must hand this step to you.</p>`)
        };
    }

    function login(token, form) {
        const r = pendingRequest(token);
        if (!r) return expired();
        if (typeof form.csrf !== 'string' || !safeEqual(form.csrf, r.csrf)) {
            return { status: 403, html: page('Request refused', '<p>Reload the page and try again.</p>') };
        }
        const a = records.account;
        if (!safeEqual(form.username || '', a.username) || !safeEqual(form.password || '', a.password)) {
            log('login_failed');
            return loginPage(r, true);
        }
        const sid = newId('sso_');
        sessions.set(sid, { accountId: a.id, expiresAt: now() + SESSION_TTL_MS });
        log('login_ok');
        return {
            status: 303,
            headers: {
                Location: `/approve/${r.token}`,
                'Set-Cookie': `${SSO_COOKIE}=${sid}; Path=/; Max-Age=${SESSION_TTL_MS / 1000}; HttpOnly; SameSite=Lax${publicUrl.startsWith('https:') ? '; Secure' : ''}`
            }
        };
    }

    function pendingRequest(token) {
        const r = byToken.get(token);
        return r && r.state === 'pending' && now() <= r.expiresAt ? r : null;
    }

    function expired() {
        return { status: 410, html: page('Link no longer valid', '<p>This approval link was already used or has expired. Go back to the form and start again.</p>') };
    }

    function returnTo(r, outcome) {
        if (!r.returnUrl) return null;
        try {
            const u = new URL(r.returnUrl);
            if (!returnOrigins.includes(u.origin)) return null;
            u.searchParams.set('fdv', outcome);
            return u.toString();
        } catch (e) {
            return null;
        }
    }

    function consentPage(token, req) {
        const r = pendingRequest(token);
        if (!r) return expired();
        if (!session(req)) return loginPage(r, false);
        const people = records.people
            .map((p) => `<label class="opt"><input type="radio" name="personId" value="${esc(p.id)}" required> ${esc(p.name)} <span class="muted">(${esc(p.relation === 'self' ? 'you' : p.relation)})</span></label>`)
            .join('');
        const claims = r.claims.map((c) => `<li>${esc(records.claims[c.claim].label)} <span class="muted">for "${esc(c.label)}"</span></li>`).join('');
        return {
            status: 200,
            html: page('Approve sharing', `
      <p class="muted">Signed in as ${esc(records.account.holderName)} (demo)</p>
      <p><strong>${esc(r.requester.owner)}</strong> wants these details from your records for <strong>${esc(r.requester.title)}</strong>:</p>
      <ul>${claims}</ul>
      <form method="post" action="/approve/${esc(r.token)}">
        <input type="hidden" name="csrf" value="${esc(r.csrf)}">
        <p><strong>Who is the ${esc(r.subject)}?</strong></p>
        ${people}
        <p class="muted">Values go directly to ${esc(r.requester.owner)}. Your AI assistant doesn't receive them. You'll return to the form after this step.</p>
        <div class="row">
          <button name="decision" value="approve" class="primary">Approve</button>
          <button name="decision" value="deny" formnovalidate>Deny</button>
        </div>
      </form>`)
        };
    }

    function submitConsent(token, form, req) {
        const r = pendingRequest(token);
        if (!r) return expired();
        if (!session(req)) return loginPage(r, false);
        if (typeof form.csrf !== 'string' || !safeEqual(form.csrf, r.csrf)) {
            return { status: 403, html: page('Request refused', '<p>Reload the page and try again.</p>') };
        }
        const decision = form.decision === 'approve' ? 'approved' : form.decision === 'deny' ? 'denied' : null;
        if (!decision) return { status: 400, html: page('Request refused', '<p>Choose Approve or Deny.</p>') };
        const person = records.people.find((p) => p.id === form.personId);
        if (decision === 'approved' && !person) {
            return { status: 400, html: page('Choose a person', '<p>Go back and choose who this is about.</p>') };
        }

        r.state = 'used'; // single use, whatever happens next
        const payload = {
            iss: issuer,
            aud: r.audience,
            requestId: r.requestId,
            jti: newId('jti_').slice(0, 40),
            iat: Math.floor(now() / 1000),
            exp: Math.floor(now() / 1000) + 15 * 60,
            outcome: decision
        };
        if (decision === 'approved') {
            payload.subjectRef = 'subj_' + createHash('sha256').update(records.account.id + ':' + person.id).digest('hex').slice(0, 16);
            payload.claims = {};
            for (const c of r.claims) {
                const value = lookupClaim(person, c.claim);
                payload.claims[c.fieldId] = value === undefined ? { claim: c.claim, status: 'not_found' } : { claim: c.claim, status: 'found', value };
            }
        }
        r.result = signResult(payload);
        log('consent_recorded', { outcome: decision });
        const back = returnTo(r, decision);
        if (back) return { status: 303, headers: { Location: back } };
        return {
            status: 200,
            html: page(decision === 'approved' ? 'Approved' : 'Denied', decision === 'approved'
                ? `<p>Your details were sent to ${esc(r.requester.owner)}. The form fills in the verified values in a few seconds.</p>`
                : `<p>Nothing was shared.</p>`)
        };
    }

    async function handle(req, res) {
        const url = new URL(req.url, 'http://localhost');
        const p = url.pathname;
        try {
            if (req.method === 'GET' && (p === '/.well-known/verifier.json' || p === '/public-key')) return sendJson(res, 200, discovery());
            if (req.method === 'GET' && p === '/health') return sendJson(res, 200, { ok: true });
            if (req.method === 'POST' && p === '/requests') {
                if (!authorized(req)) return sendJson(res, 401, { error: { code: 'UNAUTHORIZED' } });
                const out = createRequest(JSON.parse(await readBody(req) || '{}'));
                return sendJson(res, out.status, out.json);
            }
            let m = p.match(/^\/requests\/([\w-]{4,80})\/result$/);
            if (req.method === 'GET' && m) {
                if (!authorized(req)) return sendJson(res, 401, { error: { code: 'UNAUTHORIZED' } });
                const out = getResult(m[1]);
                return sendJson(res, out.status, out.json);
            }
            m = p.match(/^\/approve\/([\w-]{10,80})$/);
            if (m && req.method === 'GET') {
                return sendHtml(res, consentPage(m[1], req), formAction);
            }
            if (m && req.method === 'POST') {
                return sendHtml(res, submitConsent(m[1], Object.fromEntries(new URLSearchParams(await readBody(req))), req), formAction);
            }
            m = p.match(/^\/login\/([\w-]{10,80})$/);
            if (m && req.method === 'POST') {
                return sendHtml(res, login(m[1], Object.fromEntries(new URLSearchParams(await readBody(req)))), formAction);
            }
            return sendJson(res, 404, { error: { code: 'NOT_FOUND' } });
        } catch (e) {
            log('error', { err: String(e && e.message).slice(0, 80) });
            return sendJson(res, 400, { error: { code: 'INVALID_REQUEST' } });
        }
    }

    return { handle, server: () => http.createServer(handle), publicKeySpki: spki, _internals: { byId, byToken } };
}

function validateRequest(b, records, audiences) {
    if (!b || typeof b !== 'object') return 'INVALID_REQUEST';
    if (typeof b.requestId !== 'string' || b.requestId.length > 100) return 'INVALID_REQUEST';
    if (!audiences.includes(b.audience)) return 'UNKNOWN_AUDIENCE';
    if (!b.requester || typeof b.requester.title !== 'string' || typeof b.requester.owner !== 'string') return 'INVALID_REQUEST';
    if (typeof b.subject !== 'string' || b.subject.length > 40) return 'INVALID_REQUEST';
    if (!Array.isArray(b.claims) || b.claims.length < 1 || b.claims.length > 20) return 'INVALID_REQUEST';
    for (const c of b.claims) {
        if (!c || typeof c.fieldId !== 'string' || typeof c.claim !== 'string' || typeof c.label !== 'string') return 'INVALID_REQUEST';
        if (!records.claims[c.claim]) return 'CLAIM_NOT_SUPPORTED';
    }
    if (b.returnUrl !== undefined && (typeof b.returnUrl !== 'string' || !/^https?:\/\//.test(b.returnUrl))) return 'INVALID_REQUEST';
    return null;
}

function lookupClaim(person, claim) {
    if (claim === 'birthDate') return person.birthDate;
    if (claim === 'policyNumber') return person.policyNumber;
    if (claim === 'billedAmount') return person.bills.length ? person.bills[person.bills.length - 1].billedAmount : undefined;
    return undefined;
}

function readBody(req) {
    return new Promise((resolve, reject) => {
        let size = 0;
        const chunks = [];
        req.on('data', (c) => {
            size += c.length;
            if (size > MAX_BODY) {
                reject(new Error('body too large'));
                req.destroy();
            } else chunks.push(c);
        });
        req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
        req.on('error', reject);
    });
}

const SECURITY_HEADERS = {
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    'Cache-Control': 'no-store'
};

function sendJson(res, status, obj) {
    res.writeHead(status, { 'Content-Type': 'application/json', ...SECURITY_HEADERS });
    res.end(JSON.stringify(obj));
}

// Sign-in and approval run in the top-level window only (no framing, anti-clickjacking).
// formAction must list the allowlisted return origins: browsers apply form-action to the post-approval redirect.
function sendHtml(res, { status, html = '', headers = {} }, formAction = "'self'") {
    res.writeHead(status, {
        'Content-Type': 'text/html; charset=utf-8',
        'Content-Security-Policy': `default-src 'none'; style-src 'unsafe-inline'; form-action ${formAction}; frame-ancestors 'none'`,
        ...SECURITY_HEADERS,
        ...headers
    });
    res.end(html);
}

function cookie(req, name) {
    const m = (req.headers.cookie || '').match(new RegExp('(?:^|;\\s*)' + name + '=([\\w-]+)'));
    return m ? m[1] : null;
}

const newId = (prefix = '') => prefix + randomBytes(24).toString('base64url');

function safeEqual(a, b) {
    const ab = Buffer.from(String(a));
    const bb = Buffer.from(String(b));
    return ab.length === bb.length && timingSafeEqual(ab, bb);
}

function esc(s) {
    return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
}

function page(title, body) {
    return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)} · Acme Health records (mock)</title>
<style>
body{font-family:system-ui,sans-serif;max-width:520px;margin:40px auto;padding:0 16px;color:#1f1f1f;line-height:1.5}
.card{border:1px solid #ddd;border-radius:12px;padding:20px 24px}
.muted{color:#666;font-size:14px}.opt{display:block;margin:6px 0}
.row{display:flex;gap:8px;margin-top:16px}button{font:inherit;padding:8px 16px;border-radius:8px;border:1px solid #999;background:#fff;cursor:pointer}
button.primary{background:#1f1f1f;color:#fff;border-color:#1f1f1f}
.err{color:#b00020}input{font:inherit;padding:6px;margin-left:8px}
.badge{display:inline-block;font-size:12px;background:#eef;padding:2px 8px;border-radius:8px}
</style></head><body><div class="card"><p class="badge">Acme Health records · mock verifier</p><h1 style="font-size:20px">${esc(title)}</h1>${body}</div></body></html>`;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    const port = Number(process.env.VERIFIER_PORT || 4100);
    const verifier = createVerifier();
    // Loopback only, on both stacks: browsers may resolve "localhost" to ::1 or 127.0.0.1.
    for (const host of ['127.0.0.1', '::1']) {
        verifier.server().listen(port, host, () => console.log(`mock verifier listening on http://${host.includes(':') ? `[${host}]` : host}:${port}`));
    }
}
