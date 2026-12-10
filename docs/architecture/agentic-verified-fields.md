# Agent-verified fields (POC)

> Hackathon proof of concept. Gated by feature toggle `FT_FORMS-AGENT-VERIFIED-FIELDS`; nothing changes when it is off.

## Problem

A personal AI agent filling a form draws on many sources (email, chat, old documents), so it can put a wrong value into a
field that matters (date of birth, policy number, claim amount). The form cannot tell. For fields marked as *must-verify*,
the value must come from a trusted verifier that holds the real record, not from the agent.

## How it works

1. **Author marks a field** (field dialog, *Verification* tab) with an `fd:verification` child node, and picks the
   verifier on the form container (`fd:verificationConfig` → cloud config under
   `/conf/<site>/settings/cloudconfigs/fd-verification/<name>`; OSGi `HttpFieldVerifier` configs are the fallback):

   ```xml
   <fd:verification jcr:primaryType="nt:unstructured"
       required="{Boolean}true" claim="birthDate" subject="patient" reviewAbove="{Long}100000"/>
   ```

2. **What the agent sees** (toggle on). Server-rendered, plus a small inline script for the buttons:
   - field: `properties["fd:verification"]` in the form JSON, and the field is forced `readOnly`.
   - form: `properties["fd:verificationService"]` (endpoint, verifier name, labels, `fieldNames`, `verifiedFieldNames`,
     `authorizeUrl`, `receiptUrl`).
   - HTML: a visually hidden note (`.cmp-adaptiveform-container__verification`, `data-cmp-verification-status`) with a
     **Fill with *<verifier>*** link for agents and screen readers, and a **Verify with *<verifier>*** button under each
     verified field (`container/v2/container/verification.html`). Any button starts one approval that fills all of them;
     afterwards each field shows "✓ Verified by …". Values typed elsewhere are kept in `sessionStorage` across the
     redirect and restored on return.

3. **Sign-in by redirect** (how real "Sign in with X" flows work):
   - `GET <container>.fdverify.json?op=authorize&return=<page>` starts a challenge, sets the HttpOnly
     `fdv-binding` cookie (30 min) and redirects to the verifier's consent page.
   - The person signs in to the verifier and approves. The verifier redirects back with `?fdv=approved`, only to
     origins in `VERIFIER_RETURN_ORIGINS` (default `http://localhost:4502`).
   - On that render the server fills the verified fields from the evidence bound to the cookie
     (`AbstractFieldImpl.getDefault`). The `fdv` query parameter keeps these personal pages out of dispatcher caches.
   - The agent fills the remaining fields and submits normally. It never handles the verified values.

4. **Server is the authority** (`bundles/af-core/.../internal/verification/`):
   - `VerificationServlet` (`fdverify` selector): GET `authorize`, `status`, `receipt` (`.pdf`/`.json`), `keys`,
     `verifiers`; POST `start`, `decide`, `verify-manifest`.
   - `VerificationService`: matches submitted values to signed, single-use, time-limited evidence.
   - `SubmitGateFilter`: blocks submits to `/adobe/forms/af/submit/*` that lack valid evidence (HTTP 409:
     `VERIFICATION_REQUIRED`, `VALUE_CHANGED_AFTER_VERIFICATION`, `REPLAY_DETECTED`).
     The 409 body uses the runtime's `SSV_VALIDATION_ERROR` format, so a form with the default submit error handler
     (`submitError="[defaultSubmitErrorHandler(...)]"`) shows the reasons and the "Fill with …" instruction.
     It is an OSGi HTTP Whiteboard filter on the `com.adobe.aem.adobeapi` context, because the product
     submit servlet is a whiteboard servlet and Sling filters never see it.
   - Decision: `submitted` | `ask_user` | `human_review` | `blocked`, plus a signed (ES256) Submission Evidence Manifest.

5. **Receipt**: `<container>.fdverify.pdf?op=receipt` (linked from the thank-you message) is a PDF listing each
   field's value and source (*verified by …*, *calculated*, *default*, *entered*, *left empty*), the refused
   submit attempts, the signed token and the public key. Only the browser holding the binding cookie can download it.

## Demo runbook

1. Start the mock verifier: `cd it/mock-verifier && npm start` (port 4100, synthetic data, login `aarav` / `demo1234`).
2. Enable the toggle. Either:
   - deploy `it/config` (adds it to `DynamicToggleProviderImpl` plus a system-property monitor), or
   - start AEM with `-DFT_FORMS-AGENT-VERIFIED-FIELDS=true`.
3. Deploy `bundles/af-core`, `ui.frontend` + `ui.af.apps`, and the demo form + `/conf` from `it/content`.
   On an already-running local AEM, prefer installing only the new configs and the demo form via Package Manager:
   redeploying all of `it/config` re-applies `org.apache.felix.http.cfg.json`, which can take Jetty down until restart.
4. Open `/content/forms/af/core-components-it/samples/verification/claim.html`.
5. Flow: the agent (or person) clicks **Fill with Acme Health Records**, the person signs in and picks the patient,
   the form returns with the verified fields filled and locked, the agent fills the rest and submits, then downloads the receipt.
   Show also:
   - value changed after verification → submit blocked (409), counted on the receipt;
   - same submission replayed → `REPLAY_DETECTED`; submit without sign-in → `VERIFICATION_REQUIRED`;
   - amount above 100000 → `human_review`.

Demo data (fictional): Suresh Mehta (parent), DOB 1958-03-14, policy HLT-5678-2026, bill 4200 at City Care Hospital.

## Native OpenID4VP verifier (wallet credentials)

A verifier cloud configuration with `type="openid4vp"` makes AEM itself the OpenID4VP 1.0 verifier, so no external
verification service is needed. The person presents a digital credential (SD-JWT VC) from their wallet and AEM checks
it (`OpenId4VpFieldVerifier`, `SdJwtVerifier`, `OpenId4VpServlet`).

- Flow: **Fill with …** → `op=authorize` (binding cookie as before) → AEM consent page
  (`/bin/forms/fdverify/openid4vp?op=consent`) with an **Open wallet** link and the `openid4vp://` URI → the wallet
  fetches the unsigned request object (`client_id=redirect_uri:<response_uri>`, `nonce`, `state`, DCQL query) and posts
  `vp_token` with `direct_post` → AEM checks it and sends the browser back to the form with `fdv=approved`.
  The same-device flow uses the wallet's `redirect_uri`; the consent page also polls (`op=state`) for the cross-device flow.
- Checks: issuer JWT `typ=dc+sd-jwt`, ES256 signature by a pinned issuer key (`kid`), `iss` and `vct` as configured,
  not expired, every disclosure covered by `_sd`; KB-JWT signed by `cnf.jwk`, `aud` = client_id, `nonce`, `iat` within
  5 minutes, `sd_hash`. A failed check marks the challenge `failed` (`PROOF_INVALID`).
- Configuration (`settings/cloudconfigs/fd-verification/<name>/jcr:content`): `type=openid4vp`, `issuer`,
  `issuerJwksUrl` or inline `issuerJwks`, `vct`, `claims`, `claimPaths` (`formClaim=credential.path`), `walletUrl`
  (web wallet for the **Open wallet** link), optional `publicUrl` (the AEM origin the wallet can reach; default is the
  form's origin), `audience`, `displayName`, `subjects`.
- The wallet calls `/bin/forms/fdverify/openid4vp` without an AEM session: the servlet opts out of authentication
  (`sling.auth.requirements`), and the Sling referrer filter must exclude the path (`it/config` ships a
  `ReferrerFilterAmendmentImpl` for this). If the Granite CSRF filter rejects the anonymous POST, add the path to its
  `filter.excluded.paths`.

Demo: `cd forms-passport/mockwallet && npm start` (port 8790, prints the PIN), then open
`/content/forms/af/core-components-it/samples/verification/licence.html` and fill **Driving licence number** and
**Surname on licence** from the wallet (`KA01 20110012345`, mock issuer `https://mock-issuer.invalid`).

Cross-device (QR): the consent page also shows a QR code (rendered as SVG with the ZXing classes AEM exports from
`cq-wcm-mobile-qrcode`, imported optionally; no QR if they are missing). It encodes the `walletUrl` authorize link, or
the `openid4vp://` URI when no `walletUrl` is set. To scan with a phone, set `walletUrl` to the laptop's LAN address
(e.g. `http://192.168.1.5:8790`) and keep the phone on the same Wi-Fi. The mock wallet fetches the request and posts the
response itself, so AEM can stay on `localhost`. The phone asks for the PIN, and the desktop page redirects once it
polls `op=state`.

## Authoring UI

- **Tools → Cloud Services → Form Field Verification** (`/mnt/overlay/core/fd/cloudservices/fdverification.html/conf`)
  lists, creates, edits (Properties) and deletes verifier configurations in any `/conf` container. `/conf/global` is
  the simplest choice: every form falls back to it.
- In the form container properties, **Verification configuration** is a dropdown listing the configurations that
  resolve for the form (`VerificationConfigsDataSourceServlet`).
- Both appear only when `FT_FORMS-AGENT-VERIFIED-FIELDS` is enabled.

## Known POC limits

- Challenges, evidence and receipts are kept in memory (single node); production needs a shared store.
- The `/conf` lookup uses the request's resolver; on publish it needs a service user.
- The dispatcher must allow `GET *.fdverify.json?op=authorize` and `*.fdverify.pdf?op=receipt`.

## Tests

- Java: `mvn test -Dtest='VerificationServiceTest,OpenId4VpFieldVerifierTest' -Djacoco.skip=true` (in `bundles/af-core`)
- Mock verifier: `npm test` (in `it/mock-verifier`)

## Public demo over ngrok (one free domain)

`it/mock-verifier/tunnel-proxy.js` serves AEM and the verifier on one port (`/approve/*`, `/login/*` → verifier, rest → AEM), so a single ngrok domain is enough.

```bash
D=https://<your>.ngrok-free.dev
VERIFIER_PUBLIC_URL=$D VERIFIER_RETURN_ORIGINS="http://localhost:4502,$D" node it/mock-verifier/verifier.js
node it/mock-verifier/tunnel-proxy.js     # :4600, sets X-Forwarded-Proto=https
ngrok http 4600
```

Set `publicUrl=$D` on the cloud config (`/conf/.../fd-verification/acme/jcr:content`) and the `HttpFieldVerifier~acme` OSGi config; `baseUrl` stays `http://localhost:4100` (server-to-server). The authorize servlet honours `X-Forwarded-Proto` when building the return URL.
