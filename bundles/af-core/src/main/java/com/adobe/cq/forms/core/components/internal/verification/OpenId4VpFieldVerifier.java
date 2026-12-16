/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2026 Adobe
 ~
 ~ Licensed under the Apache License, Version 2.0 (the "License");
 ~ you may not use this file except in compliance with the License.
 ~ You may obtain a copy of the License at
 ~
 ~     http://www.apache.org/licenses/LICENSE-2.0
 ~
 ~ Unless required by applicable law or agreed to in writing, software
 ~ distributed under the License is distributed on an "AS IS" BASIS,
 ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 ~ See the License for the specific language governing permissions and
 ~ limitations under the License.
 ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~*/
package com.adobe.cq.forms.core.components.internal.verification;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Native OpenID4VP 1.0 verifier: the person presents a credential (SD-JWT VC) from their wallet and AEM checks it
 * itself, without an external verification service.
 * <ul>
 * <li>{@link #start} creates a transaction (nonce, state, DCQL query) and returns an AEM-hosted consent page that links
 * to the wallet ({@code openid4vp://} and the configured web wallet).</li>
 * <li>The wallet fetches the unsigned request object ({@code redirect_uri:} client_id prefix) and posts the
 * {@code vp_token} back ({@code direct_post}) to {@link OpenId4VpServlet}.</li>
 * <li>The presentation is verified ({@link SdJwtVerifier}) against the pinned issuer keys; the disclosed claims are
 * mapped to form claims and handed to {@link VerificationService} via {@link #fetch}.</li>
 * </ul>
 * Cloud configuration ({@code type=openid4vp}): {@code issuer}, {@code issuerJwks} (inline JWKS JSON) or
 * {@code issuerJwksUrl}, {@code vct}, {@code claims}, {@code claimPaths} ({@code claim=path.to.value}),
 * {@code walletUrl}, optional {@code publicUrl}, {@code audience}, {@code displayName}, {@code subjects}. Transactions
 * are kept in memory (single instance demo limitation).
 */
public class OpenId4VpFieldVerifier implements FieldVerifier {

    public static final String TYPE = "openid4vp";
    /** Wallet-facing endpoint, see {@link OpenId4VpServlet}. */
    public static final String ENDPOINT_PATH = "/bin/forms/fdverify/openid4vp";

    private static final Logger LOG = LoggerFactory.getLogger(OpenId4VpFieldVerifier.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_TXNS = 1000;
    private static final long JWKS_CACHE_MS = 5L * 60 * 1000;
    private static final String CREDENTIAL_QUERY_ID = "cred";

    /** Transactions of all instances; the servlet looks them up by id. */
    private static final Map<String, Txn> TXNS = new ConcurrentHashMap<>();

    private final String id;
    private final String displayName;
    private final String issuer;
    private final String audience;
    private final String vct;
    private final List<String> subjects;
    private final Map<String, List<String>> claimPaths;
    private final String inlineJwks;
    private final String jwksUrl;
    private final String walletUrl;
    private final String publicUrl;
    private final LongSupplier clock;

    private volatile List<JsonNode> cachedKeys;
    private volatile long cachedKeysAt;

    static final class Txn {
        final String id;
        final OpenId4VpFieldVerifier verifier;
        final String requestId;
        final String title;
        final List<Map<String, String>> claims;
        final String nonce = EvidenceSigner.newId("n_");
        final String state = EvidenceSigner.newId("s_");
        final String responseUri;
        final String requestUri;
        final String returnUrl;
        final long expiresAt;
        volatile String status = "pending";
        volatile String error;
        volatile String outcome;
        volatile byte[] payload;

        Txn(String id, OpenId4VpFieldVerifier verifier, String requestId, String title,
            List<Map<String, String>> claims, String endpoint, String returnUrl, long expiresAt) {
            this.id = id;
            this.verifier = verifier;
            this.requestId = requestId;
            this.title = title;
            this.claims = claims;
            this.responseUri = endpoint + "?op=response&tx=" + id;
            this.requestUri = endpoint + "?op=request&tx=" + id;
            this.returnUrl = returnUrl;
            this.expiresAt = expiresAt;
        }

        String clientId() {
            return "redirect_uri:" + responseUri;
        }
    }

    /** Answer to the wallet's direct_post. */
    public static final class WalletResponse {
        private final int status;
        private final Map<String, Object> body;

        WalletResponse(int status, Map<String, Object> body) {
            this.status = status;
            this.body = body;
        }

        public int getStatus() {
            return status;
        }

        public Map<String, Object> getBody() {
            return new LinkedHashMap<>(body);
        }
    }

    OpenId4VpFieldVerifier(@NotNull String id, @NotNull Map<String, Object> props, @NotNull LongSupplier clock) {
        this.id = id;
        this.displayName = str(props.get("displayName"), id);
        this.issuer = str(props.get("issuer"), "");
        this.audience = str(props.get("audience"), "aem-forms");
        this.vct = str(props.get("vct"), "");
        this.subjects = list(props.get("subjects"));
        this.inlineJwks = str(props.get("issuerJwks"), null);
        this.jwksUrl = str(props.get("issuerJwksUrl"), null);
        this.walletUrl = StringUtils.removeEnd(str(props.get("walletUrl"), ""), "/");
        this.publicUrl = StringUtils.removeEnd(str(props.get("publicUrl"), ""), "/");
        this.clock = clock;
        Map<String, List<String>> paths = new LinkedHashMap<>();
        for (String c : list(props.get("claims"))) {
            paths.put(c, Collections.singletonList(c));
        }
        List<String> mappings = new ArrayList<>();
        for (String entry : list(props.get("claimPaths"))) {
            mappings.addAll(Arrays.asList(entry.split(",")));
        }
        for (String mapping : mappings) {
            String claim = StringUtils.substringBefore(mapping, "=").trim();
            String path = StringUtils.substringAfter(mapping, "=").trim();
            if (!claim.isEmpty() && !path.isEmpty()) {
                paths.put(claim, Arrays.asList(path.split("\\.")));
            }
        }
        this.claimPaths = Collections.unmodifiableMap(paths);
    }

    /**
     * @param id
     *            verifier id (cloud configuration name)
     * @param props
     *            configuration properties
     * 
     * @return verifier
     */
    @NotNull
    public static OpenId4VpFieldVerifier fromProperties(@NotNull String id, @NotNull Map<String, Object> props) {
        return new OpenId4VpFieldVerifier(id, props, System::currentTimeMillis);
    }

    /**
     * @param props
     *            configuration properties
     * 
     * @return null when complete, otherwise what is missing
     */
    @Nullable
    public static String missingConfig(@NotNull Map<String, Object> props) {
        if (StringUtils.isBlank(str(props.get("issuer"), null))) {
            return "issuer";
        }
        if (StringUtils.isBlank(str(props.get("issuerJwks"), null))
            && StringUtils.isBlank(str(props.get("issuerJwksUrl"), null))) {
            return "issuerJwks or issuerJwksUrl";
        }
        if (StringUtils.isBlank(str(props.get("vct"), null))) {
            return "vct";
        }
        return list(props.get("claims")).isEmpty() ? "claims" : null;
    }

    @Override
    public @NotNull String getId() {
        return id;
    }

    @Override
    public @NotNull String getDisplayName() {
        return displayName;
    }

    @Override
    public @NotNull String getIssuer() {
        return issuer;
    }

    @Override
    public @NotNull String getAudience() {
        return audience;
    }

    @Override
    public @NotNull List<String> getClaims() {
        return new ArrayList<>(claimPaths.keySet());
    }

    @Override
    public @NotNull List<String> getSubjects() {
        return new ArrayList<>(subjects);
    }

    @Override
    public @NotNull StartResult start(@NotNull String requestId, @NotNull String title, @NotNull String subject,
        @NotNull List<Map<String, String>> claims, long expiresAt, @Nullable String returnUrl) throws IOException {
        String base = StringUtils.defaultIfBlank(publicUrl, origin(returnUrl));
        if (StringUtils.isBlank(base)) {
            throw new IOException("publicUrl is not configured and no return URL was given");
        }
        prune();
        if (TXNS.size() >= MAX_TXNS) {
            throw new IOException("Too many pending wallet requests");
        }
        String txId = EvidenceSigner.newId("tx_");
        Txn t = new Txn(txId, this, requestId, title, new ArrayList<>(claims), base + ENDPOINT_PATH,
            isHttpUrl(returnUrl) ? returnUrl : null, expiresAt);
        TXNS.put(txId, t);
        return new StartResult(txId, base + ENDPOINT_PATH + "?op=consent&tx=" + txId);
    }

    @Override
    public @NotNull FetchResult fetch(@NotNull String verifierRequestId) throws IOException {
        Txn t = TXNS.get(verifierRequestId);
        if (t == null || !t.verifier.id.equals(id) || clock.getAsLong() > t.expiresAt) {
            return new FetchResult("expired", null);
        }
        if ("failed".equals(t.status)) {
            TXNS.remove(t.id);
            throw new IOException("Wallet presentation signature/proof invalid: " + t.error);
        }
        if ("pending".equals(t.status)) {
            return new FetchResult("pending", null);
        }
        TXNS.remove(t.id);
        return new FetchResult("done", t.payload);
    }

    // ---- wallet / browser endpoints (called by OpenId4VpServlet) ----

    @Nullable
    static Txn txn(@Nullable String txId) {
        Txn t = txId == null ? null : TXNS.get(txId);
        if (t != null && t.verifier.clock.getAsLong() > t.expiresAt) {
            TXNS.remove(txId);
            return null;
        }
        return t;
    }

    /**
     * @param txId
     *            transaction id
     * 
     * @return unsigned request object (JWT, {@code alg=none}) or null if unknown/answered
     */
    @Nullable
    public static String requestObject(@Nullable String txId) {
        Txn t = txn(txId);
        if (t == null || !"pending".equals(t.status)) {
            return null;
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("client_id", t.clientId());
        req.put("response_type", "vp_token");
        req.put("response_mode", "direct_post");
        req.put("response_uri", t.responseUri);
        req.put("nonce", t.nonce);
        req.put("state", t.state);
        req.put("dcql_query", t.verifier.dcql(t.claims));
        try {
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            return enc.encodeToString(
                "{\"alg\":\"none\",\"typ\":\"oauth-authz-req+jwt\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(MAPPER.writeValueAsBytes(req)) + ".";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    ObjectNode dcql(List<Map<String, String>> claims) {
        ObjectNode cred = MAPPER.createObjectNode();
        cred.put("id", CREDENTIAL_QUERY_ID);
        cred.put("format", "dc+sd-jwt");
        cred.putObject("meta").putArray("vct_values").add(vct);
        ArrayNode cl = cred.putArray("claims");
        for (Map<String, String> c : claims) {
            List<String> path = claimPaths.get(c.get("claim"));
            if (path != null) {
                ArrayNode p = cl.addObject().putArray("path");
                path.forEach(p::add);
            }
        }
        ObjectNode q = MAPPER.createObjectNode();
        q.putArray("credentials").add(cred);
        return q;
    }

    /**
     * Handles the wallet's {@code direct_post}.
     *
     * @param txId
     *            transaction id from the response URI
     * @param params
     *            form parameters: state and vp_token, or error
     * 
     * @return status and JSON body for the wallet
     */
    @NotNull
    public static WalletResponse handleResponse(@Nullable String txId, @NotNull Map<String, String> params) {
        Txn t = txn(txId);
        if (t == null || !"pending".equals(t.status)) {
            return error(400, "invalid_request", "Unknown or already answered request");
        }
        if (!EvidenceSigner.safeEquals(t.state, params.get("state"))) {
            return error(400, "invalid_request", "state mismatch");
        }
        OpenId4VpFieldVerifier v = t.verifier;
        if (StringUtils.isNotBlank(params.get("error"))) {
            t.payload = v.payload(t, "denied", null, null);
            t.outcome = "denied";
            t.status = "done";
            return redirect(t, "denied");
        }
        try {
            SdJwtVerifier.Result r = SdJwtVerifier.verify(presentation(params.get("vp_token")), v.issuerKeys(),
                t.clientId(), t.nonce, v.clock.getAsLong() / 1000);
            if (!v.issuer.equals(r.getIssuer())) {
                throw new GeneralSecurityException("Untrusted issuer " + r.getIssuer());
            }
            if (!v.vct.equals(r.getVct())) {
                throw new GeneralSecurityException("Unexpected credential type " + r.getVct());
            }
            t.payload = v.payload(t, "approved", r, "jkt:" + r.getHolderKeyThumbprint());
            t.outcome = "approved";
            t.status = "done";
            return redirect(t, "approved");
        } catch (GeneralSecurityException | IOException e) {
            LOG.warn("OpenID4VP presentation rejected: {}", e.getMessage());
            t.error = e.getMessage();
            t.outcome = "failed";
            t.status = "failed";
            return error(400, "invalid_request", "Presentation rejected");
        }
    }

    private static String presentation(@Nullable String vpToken) throws GeneralSecurityException {
        if (StringUtils.isBlank(vpToken)) {
            throw new GeneralSecurityException("vp_token missing");
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(vpToken);
        } catch (IOException e) {
            throw new GeneralSecurityException("vp_token is not JSON");
        }
        JsonNode p = node.path(CREDENTIAL_QUERY_ID);
        if (p.isArray()) {
            p = p.path(0);
        }
        if (!p.isTextual()) {
            throw new GeneralSecurityException("vp_token has no presentation for '" + CREDENTIAL_QUERY_ID + "'");
        }
        return p.asText();
    }

    private byte[] payload(Txn t, String outcome, @Nullable SdJwtVerifier.Result r, @Nullable String subjectRef) {
        long now = clock.getAsLong();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("iss", issuer);
        p.put("aud", audience);
        p.put("requestId", t.requestId);
        p.put("jti", EvidenceSigner.newId("vp_"));
        p.put("iat", now / 1000);
        p.put("exp", now / 1000 + 300);
        p.put("outcome", outcome);
        if (subjectRef != null) {
            p.put("subjectRef", subjectRef);
        }
        Map<String, Object> claims = new LinkedHashMap<>();
        if (r != null) {
            for (Map<String, String> c : t.claims) {
                List<String> path = claimPaths.get(c.get("claim"));
                JsonNode value = path == null ? null : r.claim(path);
                Map<String, Object> entry = new LinkedHashMap<>();
                if (value == null || value.isNull() || value.isContainerNode()) {
                    entry.put("status", "not_found");
                } else {
                    entry.put("status", "found");
                    entry.put("value", MAPPER.convertValue(value, Object.class));
                }
                claims.put(c.get("fieldId"), entry);
            }
        }
        p.put("claims", claims);
        try {
            return MAPPER.writeValueAsBytes(p);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<JsonNode> issuerKeys() throws IOException, GeneralSecurityException {
        if (inlineJwks != null) {
            return keysOf(MAPPER.readTree(inlineJwks));
        }
        long now = clock.getAsLong();
        List<JsonNode> keys = cachedKeys;
        if (keys == null || now - cachedKeysAt > JWKS_CACHE_MS) {
            HttpURLConnection con = (HttpURLConnection) new URL(jwksUrl).openConnection();
            con.setConnectTimeout(5000);
            con.setReadTimeout(5000);
            con.setInstanceFollowRedirects(false);
            if (con.getResponseCode() != 200) {
                throw new IOException("Issuer JWKS returned HTTP " + con.getResponseCode());
            }
            try (InputStream in = con.getInputStream()) {
                keys = keysOf(MAPPER.readTree(in));
            }
            cachedKeys = keys;
            cachedKeysAt = now;
        }
        return keys;
    }

    private static List<JsonNode> keysOf(JsonNode jwks) throws GeneralSecurityException {
        List<JsonNode> out = new ArrayList<>();
        Iterator<JsonNode> it = jwks.path("keys").elements();
        it.forEachRemaining(out::add);
        if (out.isEmpty()) {
            throw new GeneralSecurityException("Issuer JWKS has no keys");
        }
        return out;
    }

    private static WalletResponse redirect(Txn t, String outcome) {
        Map<String, Object> body = new LinkedHashMap<>();
        String back = returnUrl(t, outcome);
        if (back != null) {
            body.put("redirect_uri", back);
        }
        return new WalletResponse(200, body);
    }

    private static WalletResponse error(int status, String code, String description) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("error_description", description);
        return new WalletResponse(status, body);
    }

    @Nullable
    static String returnUrl(Txn t, String outcome) {
        if (t.returnUrl == null) {
            return null;
        }
        return t.returnUrl + (t.returnUrl.contains("?") ? "&" : "?") + "fdv=" + outcome;
    }

    /**
     * @param txId
     *            transaction id
     * 
     * @return {@code pending | done | failed | expired} and, when finished, where to send the browser
     */
    @NotNull
    public static Map<String, Object> browserState(@Nullable String txId) {
        Txn t = txn(txId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", t == null ? "expired" : t.status);
        if (t != null && !"pending".equals(t.status)) {
            String back = returnUrl(t, t.outcome);
            if (back != null) {
                out.put("redirect", back);
            }
        }
        return out;
    }

    /**
     * @param txId
     *            transaction id
     * 
     * @return consent page HTML or null if unknown
     */
    @Nullable
    public static String consentPage(@Nullable String txId) {
        Txn t = txn(txId);
        if (t == null) {
            return null;
        }
        OpenId4VpFieldVerifier v = t.verifier;
        String query = "client_id=" + enc(t.clientId()) + "&request_uri=" + enc(t.requestUri);
        StringBuilder items = new StringBuilder();
        for (Map<String, String> c : t.claims) {
            items.append("<li>").append(html(StringUtils.defaultString(c.get("label"), c.get("claim"))))
                .append("</li>");
        }
        String walletLink = StringUtils.isBlank(v.walletUrl) ? null : v.walletUrl + "/authorize?" + query;
        // Cross-device: the phone opens the web wallet link when one is configured, otherwise the openid4vp:// URI.
        String qr = QrSvg.svg(walletLink != null ? walletLink : "openid4vp://?" + query);
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>Verify with your wallet</title>"
            + "<style>body{font-family:system-ui,sans-serif;max-width:560px;margin:40px auto;padding:0 16px;line-height:1.5}"
            + "a.btn{display:inline-block;font-size:16px;padding:10px 18px;border-radius:8px;background:#1473e6;color:#fff;"
            + "text-decoration:none}code{word-break:break-all;font-size:12px}.muted{color:#666}</style></head><body>"
            + "<h1>Verify with your wallet</h1>" + "<p><strong>" + html(t.title) + "</strong> asks "
            + html(v.displayName) + " to confirm these details from your digital credential:</p><ul>" + items
            + "</ul>"
            + (walletLink == null ? ""
                : "<p><a class=\"btn\" href=\"" + html(walletLink) + "\">Open wallet</a></p>")
            + (qr == null ? "" : "<p class=\"muted\">Or scan with your phone:</p><p id=\"qr\">" + qr + "</p>")
            + "<p class=\"muted\">Using a wallet app on your phone? Open this link there:</p>" + "<p><code>"
            + html("openid4vp://?" + query) + "</code></p>"
            + "<p id=\"st\" class=\"muted\" role=\"status\">Waiting for your wallet&hellip;</p>"
            + "<script>(function(){var u=" + jsString(ENDPOINT_PATH + "?op=state&tx=" + t.id) + ";"
            // In the form's in-page dialog, the wallet opens in a new tab so the form keeps waiting.
            + "if(window.top!==window){var a=document.querySelector('a.btn');if(a){a.target='_blank';a.rel='noopener';}}"
            + "function poll(){fetch(u,{cache:'no-store'}).then(function(r){return r.json();}).then(function(s){"
            + "if(s.redirect){location.replace(s.redirect);return;}"
            + "if(s.state==='expired'){document.getElementById('st').textContent='This request expired. Go back to the form and start again.';return;}"
            + "setTimeout(poll,2000);}).catch(function(){setTimeout(poll,4000);});}poll();})();</script>"
            + "</body></html>";
    }

    /**
     * @param outcome
     *            {@code fdv} outcome the wallet redirect carries
     * 
     * @return page shown in the tab the wallet returns to when the form is waiting in-page
     */
    @NotNull
    public static String donePage(@Nullable String outcome) {
        boolean ok = "approved".equals(outcome);
        String msg = ok ? "Verified. Your details were sent to the form." : "Verification was not completed.";
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>" + html(msg)
            + "</title>"
            + "<style>body{font-family:system-ui,sans-serif;max-width:560px;margin:40px auto;padding:0 16px;"
            + "line-height:1.5}</style></head><body><h1>" + (ok ? "&#10003; " : "") + html(msg) + "</h1>"
            + "<p>You can close this tab and return to the form.</p></body></html>";
    }

    // ---- helpers ----

    private static void prune() {
        TXNS.values().removeIf(t -> t.verifier.clock.getAsLong() > t.expiresAt);
    }

    static void clearForTests() {
        TXNS.clear();
    }

    @Nullable
    private static String origin(@Nullable String url) {
        if (!isHttpUrl(url)) {
            return null;
        }
        try {
            URI u = new URI(url);
            return u.getScheme() + "://" + u.getRawAuthority();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean isHttpUrl(@Nullable String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    private static String str(Object o, String def) {
        return o == null || StringUtils.isBlank(String.valueOf(o)) ? def : String.valueOf(o).trim();
    }

    private static List<String> list(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof String[]) {
            out.addAll(Arrays.asList((String[]) o));
        } else if (o instanceof Iterable) {
            for (Object x : (Iterable<?>) o) {
                out.add(String.valueOf(x));
            }
        } else if (o != null && StringUtils.isNotBlank(String.valueOf(o))) {
            out.addAll(Arrays.asList(String.valueOf(o).split("\\s*,\\s*")));
        }
        out.removeIf(StringUtils::isBlank);
        return Collections.unmodifiableList(out);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String html(String s) {
        return StringUtils.replaceEach(StringUtils.defaultString(s), new String[] { "&", "<", ">", "\"", "'" },
            new String[] { "&amp;", "&lt;", "&gt;", "&quot;", "&#39;" });
    }

    private static String jsString(String s) {
        try {
            return MAPPER.writeValueAsString(s).replace("<", "\\u003c");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
