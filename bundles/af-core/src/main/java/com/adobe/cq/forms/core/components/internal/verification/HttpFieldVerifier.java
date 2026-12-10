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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Generic HTTP verifier client. One OSGi factory configuration per trusted verifier.
 * <p>
 * Protocol (server-to-server, the browser and the agent never see results):
 * <ul>
 * <li>{@code GET {baseUrl}/.well-known/verifier.json} - issuer, claims, ES256 public key</li>
 * <li>{@code POST {baseUrl}/requests} (Bearer client secret) - create a consent request, returns consentUrl</li>
 * <li>{@code GET {baseUrl}/requests/{id}/result} (Bearer) - pending | expired | done + signed result</li>
 * </ul>
 */
@Component(service = FieldVerifier.class, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = HttpFieldVerifier.Config.class, factory = true)
public class HttpFieldVerifier implements FieldVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(HttpFieldVerifier.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern SAFE_ID = Pattern.compile("[\\w-]{4,100}");

    @ObjectClassDefinition(
        name = "Adaptive Form Field Verifier (agent-verified fields, demo)",
        description = "A trusted verifier that can attest field values (e.g. date of birth) after user consent.")
    public @interface Config {
        @AttributeDefinition(name = "Id", description = "Referenced from fd:verification/verifier on a field")
        String id();

        @AttributeDefinition(name = "Display name")
        String displayName() default "";

        @AttributeDefinition(name = "Issuer", description = "Expected iss in signed results")
        String issuer();

        @AttributeDefinition(name = "Base URL", description = "Server-to-server base URL of the verifier")
        String baseUrl();

        @AttributeDefinition(
            name = "Public URL",
            description = "Origin the user's browser uses for the consent page (defaults to base URL)")
        String publicUrl() default "";

        @AttributeDefinition(name = "Client secret", type = AttributeType.PASSWORD)
        String clientSecret();

        @AttributeDefinition(name = "Audience", description = "This deployment's audience id at the verifier")
        String audience();

        @AttributeDefinition(name = "Claims", description = "Attributes this verifier can attest")
        String[] claims() default {};

        @AttributeDefinition(name = "Subjects")
        String[] subjects() default { "subject" };

        @AttributeDefinition(
            name = "Public key (optional)",
            description = "Base64 SPKI DER ES256 key. If empty it is fetched from {baseUrl}/.well-known/verifier.json")
        String publicKey() default "";

        @AttributeDefinition(name = "Timeout (ms)")
        int timeoutMs() default 5000;
    }

    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private Config config;
    private volatile PublicKey cachedKey;

    @Activate
    protected void activate(Config config) {
        this.config = config;
        this.cachedKey = null;
    }

    /**
     * Builds a verifier from cloud configuration properties named like {@link Config}.
     *
     * @param id
     *            cloud configuration name
     * @param props
     *            properties (clientSecret already decrypted)
     * @return verifier
     */
    @NotNull
    static HttpFieldVerifier fromProperties(@NotNull String id, @NotNull Map<String, Object> props) {
        Config cfg = (Config) Proxy.newProxyInstance(Config.class.getClassLoader(), new Class<?>[] { Config.class },
            (proxy, method, args) -> {
                String name = method.getName();
                if (method.getDeclaringClass() == Object.class) {
                    return "equals".equals(name) ? proxy == args[0] : "hashCode".equals(name) ? id.hashCode() : id;
                }
                if ("id".equals(name)) {
                    return id;
                }
                if ("annotationType".equals(name)) {
                    return Config.class;
                }
                Object v = props.get(name);
                Class<?> type = method.getReturnType();
                if (v == null || "".equals(v)) {
                    Object d = method.getDefaultValue();
                    return d != null ? d : type == String[].class ? new String[0] : "";
                }
                if (type == String[].class) {
                    return v instanceof String[] ? v : new String[] { String.valueOf(v) };
                }
                if (type == int.class) {
                    return v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v));
                }
                return String.valueOf(v);
            });
        HttpFieldVerifier v = new HttpFieldVerifier();
        v.activate(cfg);
        return v;
    }

    @Override
    @NotNull
    public String getId() {
        return config.id();
    }

    @Override
    @NotNull
    public String getDisplayName() {
        return StringUtils.defaultIfBlank(config.displayName(), config.id());
    }

    @Override
    @NotNull
    public String getIssuer() {
        return config.issuer();
    }

    @Override
    @NotNull
    public String getAudience() {
        return config.audience();
    }

    @Override
    @NotNull
    public List<String> getClaims() {
        return config.claims() == null ? Collections.emptyList() : Arrays.asList(config.claims());
    }

    @Override
    @NotNull
    public List<String> getSubjects() {
        return config.subjects() == null ? Collections.emptyList() : Arrays.asList(config.subjects());
    }

    private String base() {
        return StringUtils.removeEnd(config.baseUrl(), "/");
    }

    private String publicBase() {
        return StringUtils.removeEnd(StringUtils.defaultIfBlank(config.publicUrl(), config.baseUrl()), "/");
    }

    @Override
    @NotNull
    public StartResult start(@NotNull String requestId, @NotNull String title, @NotNull String subject,
        @NotNull List<Map<String, String>> claims, long expiresAt, @Nullable String returnUrl) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requestId", requestId);
        body.put("audience", config.audience());
        Map<String, String> requester = new LinkedHashMap<>();
        requester.put("formId", StringUtils.left(requestId, 60));
        requester.put("title", StringUtils.left(title, 120));
        requester.put("owner", StringUtils.left(title, 120));
        body.put("requester", requester);
        body.put("subject", subject);
        body.put("claims", claims);
        body.put("expiresAt", expiresAt);
        if (StringUtils.startsWithAny(returnUrl, "http://", "https://")) {
            body.put("returnUrl", returnUrl);
        }
        JsonNode out = send(base() + "/requests", MAPPER.writeValueAsBytes(body), true, 201);
        String id = out.path("verifierRequestId").asText("");
        String consentUrl = out.path("consentUrl").asText("");
        if (!SAFE_ID.matcher(id).matches() || !consentUrl.startsWith(publicBase() + "/approve/")) {
            throw new IOException("verifier returned an unexpected response");
        }
        return new StartResult(id, consentUrl);
    }

    @Override
    @NotNull
    public FetchResult fetch(@NotNull String verifierRequestId) throws IOException {
        if (!SAFE_ID.matcher(verifierRequestId).matches()) {
            throw new IOException("bad request id");
        }
        JsonNode out = send(
            base() + "/requests/" + URLEncoder.encode(verifierRequestId, StandardCharsets.UTF_8.name()) + "/result",
            null, true, 200);
        String state = out.path("state").asText("");
        if (!"done".equals(state)) {
            return new FetchResult("expired".equals(state) ? "expired" : "pending", null);
        }
        JsonNode result = out.path("result");
        if (!"ES256".equals(result.path("alg").asText())) {
            throw new IOException("unsupported algorithm");
        }
        byte[] payload;
        byte[] sig;
        try {
            payload = Base64.getUrlDecoder().decode(result.path("payload").asText(""));
            sig = Base64.getUrlDecoder().decode(result.path("signature").asText(""));
        } catch (IllegalArgumentException e) {
            throw new IOException("malformed result", e);
        }
        if (!EvidenceSigner.verifyBytes(publicKey(), payload, sig)) {
            cachedKey = null; // key may have rotated; next poll refetches
            throw new IOException("invalid verifier signature");
        }
        return new FetchResult("done", payload);
    }

    private PublicKey publicKey() throws IOException {
        PublicKey k = cachedKey;
        if (k != null) {
            return k;
        }
        String spki = config.publicKey();
        if (StringUtils.isBlank(spki)) {
            JsonNode d = send(base() + "/.well-known/verifier.json", null, false, 200);
            if (!config.issuer().equals(d.path("issuer").asText())
                || !"ES256".equals(d.path("publicKey").path("alg").asText())) {
                throw new IOException("verifier discovery mismatch");
            }
            spki = d.path("publicKey").path("key").asText("");
        }
        try {
            k = EvidenceSigner.parsePublicKey(spki);
        } catch (GeneralSecurityException e) {
            throw new IOException("bad verifier key", e);
        }
        cachedKey = k;
        return k;
    }

    private JsonNode send(String url, byte[] postBody, boolean authenticated, int expected) throws IOException {
        if (!StringUtils.startsWithAny(url, "http://", "https://")) {
            throw new IOException("verifier base URL must be http(s)");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(config.timeoutMs());
            conn.setReadTimeout(config.timeoutMs());
            conn.setRequestProperty("Accept", "application/json");
            if (authenticated) {
                conn.setRequestProperty("Authorization", "Bearer " + config.clientSecret());
            }
            if (postBody != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(postBody);
                }
            }
            int status = conn.getResponseCode();
            if (status != expected) {
                LOG.warn("Verifier {} returned HTTP {}", config.id(), status);
                throw new IOException("verifier HTTP " + status);
            }
            try (InputStream in = conn.getInputStream()) {
                return MAPPER.readTree(readLimited(in));
            }
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            bos.write(buf, 0, n);
            if (bos.size() > MAX_RESPONSE_BYTES) {
                throw new IOException("verifier response too large");
            }
        }
        return bos.toByteArray();
    }
}
