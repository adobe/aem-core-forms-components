/*
 * Demo-only: one local port for a single public tunnel (ngrok free has one domain).
 * /approve/* and /login/* go to the mock verifier, everything else to AEM.
 * Usage: node tunnel-proxy.js  (PROXY_PORT=4600, AEM=4502, VERIFIER=4100)
 */
import http from 'node:http';

const port = Number(process.env.PROXY_PORT || 4600);
const aem = Number(process.env.AEM_PORT || 4502);
const verifier = Number(process.env.VERIFIER_PORT || 4100);

http.createServer((req, res) => {
    const target = /^\/(approve|login)\//.test(req.url) ? verifier : aem;
    const headers = { ...req.headers, 'x-forwarded-proto': req.headers['x-forwarded-proto'] || 'https' };
    const up = http.request({ host: '127.0.0.1', port: target, method: req.method, path: req.url, headers }, (r) => {
        res.writeHead(r.statusCode, r.headers);
        r.pipe(res);
    });
    up.on('error', () => { if (!res.headersSent) res.writeHead(502); res.end('upstream unavailable'); });
    req.pipe(up);
}).listen(port, '127.0.0.1', () => console.log(`tunnel proxy on ${port} -> verifier ${verifier} / AEM ${aem}`));
