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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.sling.api.resource.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(AemContextExtension.class)
public class OpenId4VpFieldVerifierTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final String ISSUER = "https://issuer.test";
    private static final String VCT = "urn:test:health_card:1";
    private static final String RETURN = "http://localhost:4504/content/forms/af/claim.html";

    private final AemContext context = FormsCoreComponentTestContext.newAemContext();
    private final AtomicLong now = new AtomicLong(1_700_000_000_000L);
    private KeyPair issuerKey;
    private KeyPair deviceKey;
    private VerificationService service;
    private Resource form;

    @BeforeEach
    void setUp() throws Exception {
        context.load().json("/form/verification" + FormsCoreComponentTestContext.TEST_CONTENT_JSON, "/content");
        form = context.resourceResolver().getResource("/content/claimform");
        issuerKey = newKey();
        deviceKey = newKey();
        Map<String, Object> props = new HashMap<>();
        props.put("displayName", "Test wallet");
        props.put("issuer", ISSUER);
        props.put("audience", "aem-forms-demo");
        props.put("vct", VCT);
        props.put("issuerJwks", "{\"keys\":[" + MAPPER.writeValueAsString(jwk(issuerKey, "k1")) + "]}");
        props.put("claims", new String[] { "birthDate", "policyNumber", "billedAmount" });
        props.put("claimPaths",
            new String[] { "birthDate=birth_date", "policyNumber=policy.number", "billedAmount=billed_amount" });
        props.put("walletUrl", "http://localhost:8790");
        props.put("subjects", new String[] { "patient" });
        VerifierRegistry registry = new VerifierRegistry();
        registry.bindVerifier(new OpenId4VpFieldVerifier("acme-health-records", props, now::get));
        service = new VerificationService();
        service.setRegistry(registry);
        service.setClock(now::get);
    }

    @AfterEach
    void tearDown() {
        OpenId4VpFieldVerifier.clearForTests();
    }

    @Test
    void walletPresentationFillsVerifiedFields() throws Exception {
        Map<String, Object> started = start();
        String consent = (String) started.get("consentUrl");
        assertTrue(
            consent.startsWith("http://localhost:4504" + OpenId4VpFieldVerifier.ENDPOINT_PATH + "?op=consent&tx="));
        String tx = consent.substring(consent.indexOf("tx=") + 3);
        assertTrue(OpenId4VpFieldVerifier.consentPage(tx).contains("http://localhost:8790/authorize?client_id="));
        assertTrue(OpenId4VpFieldVerifier.consentPage(tx).contains("<svg"), "QR code for cross-device scanning");
        assertTrue(OpenId4VpFieldVerifier.consentPage(tx).contains("a.target='_blank'"),
            "wallet opens in a new tab when framed");
        assertTrue(OpenId4VpFieldVerifier.donePage("approved").contains("Verified"));
        assertFalse(OpenId4VpFieldVerifier.donePage("<x>").contains("<x>"));

        JsonNode req = requestObject(tx);
        assertEquals("redirect_uri:" + req.path("response_uri").asText(), req.path("client_id").asText());
        assertEquals("[\"policy\",\"number\"]", req.at("/dcql_query/credentials/0/claims/1/path").toString());

        OpenId4VpFieldVerifier.WalletResponse r = OpenId4VpFieldVerifier.handleResponse(tx,
            walletResponse(req, req.path("client_id").asText(), req.path("nonce").asText(), issuerKey));
        assertEquals(200, r.getStatus(), String.valueOf(r.getBody()));
        assertEquals(RETURN + "?fdv=approved", r.getBody().get("redirect_uri"));

        Map<String, Object> st = service.status((String) started.get("challengeId"), (String) started.get("binding"));
        assertEquals("verified", st.get("state"), String.valueOf(st));
        Map<String, Object> values = new HashMap<>();
        for (Object f : (List<?>) st.get("fields")) {
            Map<?, ?> m = (Map<?, ?>) f;
            assertEquals("verified", m.get("status"));
            values.put((String) m.get("name"), m.get("value"));
        }
        assertEquals("1958-03-14", values.get("patientDob"));
        assertEquals("HLT-5678-2026", values.get("policyNumber"));
        assertEquals(4200, values.get("claimAmount"));
        assertNull(OpenId4VpFieldVerifier.requestObject(tx), "request is single use");
    }

    @Test
    void fieldWithoutSubjectUsesTheVerifiersOnlySubject() throws Exception {
        Resource rule = context.resourceResolver().getResource("/content/claimform/panel/patientDob/fd:verification");
        rule.adaptTo(org.apache.sling.api.resource.ModifiableValueMap.class).remove("subject");
        Map<String, Object> started = start();
        assertNotNull(started.get("consentUrl"), String.valueOf(started));
    }

    @Test
    void rejectsPresentationNotBoundToThisRequest() throws Exception {
        Map<String, Object> started = start();
        String tx = txOf(started);
        JsonNode req = requestObject(tx);
        OpenId4VpFieldVerifier.WalletResponse r = OpenId4VpFieldVerifier.handleResponse(tx,
            walletResponse(req, req.path("client_id").asText(), "other-nonce", issuerKey));
        assertEquals(400, r.getStatus());
        Map<String, Object> st = service.status((String) started.get("challengeId"), (String) started.get("binding"));
        assertEquals("failed", st.get("state"), String.valueOf(st));
    }

    @Test
    void rejectsUntrustedIssuerAndWrongState() throws Exception {
        String tx = txOf(start());
        JsonNode req = requestObject(tx);
        Map<String, String> forged = walletResponse(req, req.path("client_id").asText(), req.path("nonce").asText(),
            newKey());
        assertEquals(400, OpenId4VpFieldVerifier.handleResponse(tx, forged).getStatus());

        String tx2 = txOf(start());
        JsonNode req2 = requestObject(tx2);
        Map<String, String> wrongState = walletResponse(req2, req2.path("client_id").asText(),
            req2.path("nonce").asText(), issuerKey);
        wrongState.put("state", "s_guess");
        assertEquals(400, OpenId4VpFieldVerifier.handleResponse(tx2, wrongState).getStatus());
    }

    @Test
    void walletDeclineIsDenied() throws Exception {
        Map<String, Object> started = start();
        String tx = txOf(started);
        Map<String, String> params = new HashMap<>();
        params.put("state", requestObject(tx).path("state").asText());
        params.put("error", "access_denied");
        assertEquals(RETURN + "?fdv=denied",
            OpenId4VpFieldVerifier.handleResponse(tx, params).getBody().get("redirect_uri"));
        assertEquals("denied",
            service.status((String) started.get("challengeId"), (String) started.get("binding")).get("state"));
    }

    // ---- test wallet ----

    private Map<String, Object> start() throws Exception {
        return service.start(form, "Claim", Collections.emptyList(), Collections.emptyMap(), RETURN);
    }

    private static String txOf(Map<String, Object> started) {
        String consent = (String) started.get("consentUrl");
        return consent.substring(consent.indexOf("tx=") + 3);
    }

    private static JsonNode requestObject(String tx) throws Exception {
        String jwt = OpenId4VpFieldVerifier.requestObject(tx);
        assertNotNull(jwt);
        String[] p = jwt.split("\\.", -1);
        assertEquals("none", MAPPER.readTree(Base64.getUrlDecoder().decode(p[0])).path("alg").asText());
        return MAPPER.readTree(Base64.getUrlDecoder().decode(p[1]));
    }

    private Map<String, String> walletResponse(JsonNode req, String aud, String nonce, KeyPair signer)
        throws Exception {
        Map<String, Object> policy = new LinkedHashMap<>();
        List<String> policySd = new ArrayList<>();
        List<String> rootSd = new ArrayList<>();
        List<String> disclosures = new ArrayList<>();
        disclosures.add(disclose("birth_date", "1958-03-14", rootSd));
        disclosures.add(disclose("number", "HLT-5678-2026", policySd));
        disclosures.add(disclose("billed_amount", 4200, rootSd));
        policy.put("_sd", policySd);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("vct", VCT);
        payload.put("exp", now.get() / 1000 + 3600);
        payload.put("_sd_alg", "sha-256");
        payload.put("_sd", rootSd);
        payload.put("policy", policy);
        payload.put("cnf", Collections.singletonMap("jwk", jwk(deviceKey, null)));
        String issuerJwt = sign("{\"alg\":\"ES256\",\"typ\":\"dc+sd-jwt\",\"kid\":\"k1\"}", payload, signer);
        StringBuilder sd = new StringBuilder(issuerJwt).append('~');
        for (String d : disclosures) {
            sd.append(d).append('~');
        }
        Map<String, Object> kb = new LinkedHashMap<>();
        kb.put("iat", now.get() / 1000);
        kb.put("aud", aud);
        kb.put("nonce", nonce);
        kb.put("sd_hash", b64Sha(sd.toString()));
        String presentation = sd + sign("{\"alg\":\"ES256\",\"typ\":\"kb+jwt\"}", kb, deviceKey);
        Map<String, String> params = new HashMap<>();
        params.put("state", req.path("state").asText());
        params.put("vp_token",
            MAPPER.writeValueAsString(Collections.singletonMap("cred", Arrays.asList(presentation))));
        return params;
    }

    private static String disclose(String name, Object value, List<String> sdOut) throws Exception {
        String d = B64.encodeToString(MAPPER.writeValueAsBytes(Arrays.asList("salt-" + name, name, value)));
        sdOut.add(b64Sha(d));
        return d;
    }

    private static String sign(String header, Object payload, KeyPair key) throws Exception {
        String input = B64.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "."
            + B64.encodeToString(MAPPER.writeValueAsBytes(payload));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key.getPrivate());
        s.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + B64.encodeToString(derToRaw(s.sign()));
    }

    private static byte[] derToRaw(byte[] der) {
        int rLen = der[3];
        byte[] r = Arrays.copyOfRange(der, 4, 4 + rLen);
        int sLen = der[5 + rLen];
        byte[] s = Arrays.copyOfRange(der, 6 + rLen, 6 + rLen + sLen);
        byte[] out = new byte[64];
        copyInt(r, out, 0);
        copyInt(s, out, 32);
        return out;
    }

    private static void copyInt(byte[] v, byte[] out, int off) {
        int len = Math.min(v.length, 32);
        System.arraycopy(v, v.length - len, out, off + 32 - len, len);
    }

    private static String b64Sha(String s) throws Exception {
        return B64.encodeToString(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII)));
    }

    private static KeyPair newKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static Map<String, Object> jwk(KeyPair key, String kid) {
        ECPublicKey pub = (ECPublicKey) key.getPublic();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kty", "EC");
        m.put("crv", "P-256");
        m.put("x", B64.encodeToString(fixed(pub.getW().getAffineX())));
        m.put("y", B64.encodeToString(fixed(pub.getW().getAffineY())));
        if (kid != null) {
            m.put("kid", kid);
        }
        return m;
    }

    private static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray();
        byte[] out = new byte[32];
        copyInt(b, out, 0);
        return out;
    }
}
