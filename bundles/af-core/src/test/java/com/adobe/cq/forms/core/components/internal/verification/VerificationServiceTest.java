/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2024 Adobe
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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.sling.api.resource.Resource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.adobe.cq.export.json.SlingModelFilter;
import com.adobe.cq.forms.core.Utils;
import com.adobe.cq.forms.core.components.internal.form.FeatureToggleConstants;
import com.adobe.cq.forms.core.components.models.form.DatePicker;
import com.adobe.cq.forms.core.components.models.form.FormContainer;
import com.adobe.cq.forms.core.components.models.form.TextInput;
import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(AemContextExtension.class)
public class VerificationServiceTest {

    private static final String FORM = "/content/claimform";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AemContext context = FormsCoreComponentTestContext.newAemContext();
    private final AtomicLong now = new AtomicLong(1_700_000_000_000L);
    private StubVerifier stub;
    private VerificationService service;
    private Resource form;

    @BeforeEach
    void setUp() {
        context.load().json("/form/verification" + FormsCoreComponentTestContext.TEST_CONTENT_JSON, "/content");
        form = context.resourceResolver().getResource(FORM);
        context.registerService(SlingModelFilter.class, new SlingModelFilter() {
            @Override
            public Map<String, Object> filterProperties(Map<String, Object> map) {
                return map;
            }

            @Override
            public Iterable<Resource> filterChildResources(Iterable<Resource> childResources) {
                return childResources;
            }
        });
        stub = new StubVerifier();
        VerifierRegistry registry = new VerifierRegistry();
        registry.bindVerifier(stub);
        service = new VerificationService();
        service.setRegistry(registry);
        service.setClock(now::get);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS);
    }

    @Test
    void signerDetectsTampering() {
        EvidenceSigner signer = new EvidenceSigner();
        Map<String, Object> payload = new HashMap<>();
        payload.put("a", 1);
        String token = signer.sign(payload);
        assertEquals(1, signer.verify(token).get("a"));
        String tampered = token.substring(0, 5) + (token.charAt(5) == 'A' ? 'B' : 'A') + token.substring(6);
        assertNull(signer.verify(tampered));
        assertNull(new EvidenceSigner().verify(token));
    }

    @Test
    void selfEnteredValuesAreLabelledNotBlocked() throws Exception {
        Map<String, Object> out = service.decide(form, data("1958-03-14", "HLT-5678-2026", 4200),
            Collections.emptyList(), null, false, null);
        assertEquals(VerificationConstants.DECISION_SUBMITTED, out.get("decision"), String.valueOf(out.get("reasons")));
        List<?> records = (List<?>) ((Map<?, ?>) ((Map<?, ?>) out.get("manifest")).get("manifest"))
            .get("verifiedFields");
        assertEquals(3, records.size());
        records.forEach(
            r -> assertEquals(VerificationConstants.ASSURANCE_SELF_ENTERED, ((Map<?, ?>) r).get("assurance")));

        JsonNode typedByAgent = MAPPER.readTree("{\"fields\":{\"policyNumber\":{\"origin\":\"assistant\"}}}");
        Map<String, Object> agent = service.decide(form, data("1958-03-14", "HLT-5678-2026", 4200),
            Collections.emptyList(), null, typedByAgent, false, null);
        String lines = String
            .valueOf(((Map<?, ?>) ((Map<?, ?>) agent.get("manifest")).get("manifest")).get("evidence"));
        assertTrue(lines.contains("reportedOrigin=assistant"), lines);
        @SuppressWarnings("unchecked")
        Map<String, Object> record = (Map<String, Object>) agent.get("manifest");
        assertTrue(DorPdf.render(record, "Claim").length > 0);
    }

    @Test
    void verifiedFlowSubmitsAndBlocksReplay() throws Exception {
        List<String> evidence = verify(4200);
        JsonNode data = data("1958-03-14", "hlt-5678-2026 ", 4200.0);
        Map<String, Object> out = service.decide(form, data, evidence, null, true, "sub-test-0001");
        assertEquals(VerificationConstants.DECISION_SUBMITTED, out.get("decision"), String.valueOf(out.get("reasons")));
        assertNotNull(service.getManifest("sub-test-0001"));

        Map<String, Object> replay = service.decide(form, data, evidence, null, true, null);
        assertEquals(VerificationConstants.DECISION_BLOCKED, replay.get("decision"));
        assertTrue(replay.get("reasons").toString().contains(VerificationConstants.CODE_REPLAY_DETECTED));
    }

    @Test
    void evidenceListsCategoriesAndBlockedAttempts() throws Exception {
        List<String> evidence = verify(4200);
        String ref = "sub-test-0002";
        service.decide(form, data("1958-03-14", "HLT-5678-2026", 4200), evidence, null, true, null);
        assertEquals(VerificationConstants.DECISION_BLOCKED, service
            .decide(form, data("1958-03-14", "HLT-5678-2026", 4200), evidence, null, true, ref).get("decision"));
        evidence = verify(4200);
        Map<String, Object> origins = new java.util.HashMap<>();
        origins.put("claimantName", "agentEntered");
        JsonNode ctx = MAPPER.readTree("{\"aiAgent\":true,\"events\":[{\"type\":\"edit_attempt\"}]}");
        Map<String, Object> out = service.decide(form, data("1958-03-14", "HLT-5678-2026", 4200), evidence, origins,
            ctx, true, ref);
        Map<?, ?> manifest = (Map<?, ?>) ((Map<?, ?>) out.get("manifest")).get("manifest");
        String evidence2 = String.valueOf(manifest.get("evidence"));
        assertTrue(evidence2.contains("category=verified"), evidence2);
        assertEquals(1, ((List<?>) manifest.get("blockedAttempts")).size());
        assertEquals(Boolean.TRUE, manifest.get("aiAgentDeclared"));
    }

    @Test
    void unresolvedConflictAsksAndLowConfidenceGoesToHuman() throws Exception {
        List<String> evidence = verify(4200);
        JsonNode data = data("1958-03-14", "HLT-5678-2026", 4200);
        JsonNode conflict = MAPPER.readTree("{\"fields\":{\"claimantName\":{\"origin\":\"profileLookup\","
            + "\"conflict\":{\"values\":[\"Aarav Mehta\",\"A. Mehta\"],\"resolved\":false}}}}");
        Map<String, Object> ask = service.decide(form, data, evidence, null, conflict, false, null);
        assertEquals(VerificationConstants.DECISION_ASK_USER, ask.get("decision"));
        assertTrue(ask.get("reasons").toString().contains(VerificationConstants.CODE_SOURCE_CONFLICT));

        JsonNode low = MAPPER.readTree("{\"fields\":{\"claimantName\":{\"origin\":\"documentExtraction\","
            + "\"sourceRef\":\"id-card.pdf\",\"confidence\":0.7,\"firstValue\":\"Aarav Mehta\"}}}");
        Map<String, Object> human = service.decide(form, data, evidence, null, low, false, null);
        assertEquals(VerificationConstants.DECISION_HUMAN_REVIEW, human.get("decision"));
        Map<?, ?> line = (Map<?, ?>) ((List<?>) ((Map<?, ?>) ((Map<?, ?>) human.get("manifest")).get("manifest"))
            .get("evidence")).get(0);
        assertEquals("documentExtraction", line.get("category"));
        assertEquals("id-card.pdf", line.get("source"));

        JsonNode reviewed = MAPPER.readTree("{\"fields\":{\"claimantName\":{\"origin\":\"documentExtraction\","
            + "\"confidence\":0.7,\"firstValue\":\"Arav Mehta\",\"review\":\"user_reviewed_modified\"}}}");
        assertEquals(VerificationConstants.DECISION_SUBMITTED,
            service.decide(form, data, evidence, null, reviewed, false, null).get("decision"));
    }

    @Test
    void changedValueIsLabelledNotVerified() throws Exception {
        List<String> evidence = verify(4200);
        Map<String, Object> out = service.decide(form, data("1958-03-14", "HLT-5678-2026", 4500), evidence, null, false,
            null);
        assertEquals(VerificationConstants.DECISION_SUBMITTED, out.get("decision"));
        assertTrue(verifiedFields(out).contains("assurance=changed"), verifiedFields(out));
    }

    @Test
    void expiredEvidenceIsLabelledNotVerified() throws Exception {
        List<String> evidence = verify(4200);
        now.addAndGet(VerificationConstants.EVIDENCE_TTL_MS + 1);
        Map<String, Object> out = service.decide(form, data("1958-03-14", "HLT-5678-2026", 4200), evidence, null, false,
            null);
        assertEquals(VerificationConstants.DECISION_SUBMITTED, out.get("decision"));
        assertTrue(verifiedFields(out).contains("assurance=expired"), verifiedFields(out));
    }

    private static String verifiedFields(Map<String, Object> out) {
        return String.valueOf(((Map<?, ?>) ((Map<?, ?>) out.get("manifest")).get("manifest")).get("verifiedFields"));
    }

    @Test
    void highAmountGoesToHumanReview() throws Exception {
        List<String> evidence = verify(250000);
        Map<String, Object> out = service.decide(form, data("1958-03-14", "HLT-5678-2026", 250000), evidence, null,
            false, null);
        assertEquals(VerificationConstants.DECISION_HUMAN_REVIEW, out.get("decision"));
    }

    @Test
    void statusRequiresBindingAndRejectsWrongRequestId() throws Exception {
        Map<String, Object> started = service.start(form, "Claim", Collections.emptyList(), Collections.emptyMap(),
            null);
        String id = (String) started.get("challengeId");
        assertThrows(VerificationService.VerificationException.class, () -> service.status(id, "bk_wrong"));
        stub.requestIdOverride = "ch_other";
        stub.billed = 4200;
        stub.done = true;
        Map<String, Object> st = service.status(id, (String) started.get("binding"));
        assertEquals("failed", st.get("state"));
    }

    @Test
    void exportsPolicyAndKeepsFieldEditableWhenToggleOn() {
        System.setProperty(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS, "true");
        DatePicker dob = Utils.getComponentUnderTest(FORM + "/panel/patientDob", DatePicker.class, context);
        assertFalse(dob.isReadOnly());
        Map<?, ?> policy = (Map<?, ?>) dob.getProperties().get(VerificationConstants.FD_VERIFICATION);
        assertEquals("birthDate", policy.get("claim"));
        assertEquals(Boolean.FALSE, policy.get("agentWritable"));
        assertEquals(Boolean.TRUE, policy.get("userWritable"));
        TextInput name = Utils.getComponentUnderTest(FORM + "/claimantName", TextInput.class, context);
        assertFalse(name.isReadOnly());
        FormContainer container = Utils.getComponentUnderTest(FORM, FormContainer.class, context);
        assertNotNull(container.getProperties().get(VerificationConstants.FD_VERIFICATION_SERVICE));
    }

    @Test
    void exportsNothingWhenToggleOff() {
        DatePicker dob = Utils.getComponentUnderTest(FORM + "/panel/patientDob", DatePicker.class, context);
        assertFalse(dob.isReadOnly());
        assertNull(dob.getProperties().get(VerificationConstants.FD_VERIFICATION));
        FormContainer container = Utils.getComponentUnderTest(FORM, FormContainer.class, context);
        assertNull(container.getProperties().get(VerificationConstants.FD_VERIFICATION_SERVICE));
    }

    private List<String> verify(Number billed) throws Exception {
        Map<String, Object> started = service.start(form, "Claim", Collections.emptyList(), Collections.emptyMap(),
            null);
        String id = (String) started.get("challengeId");
        String binding = (String) started.get("binding");
        assertEquals("pending", service.status(id, binding).get("state"));
        stub.billed = billed;
        stub.done = true;
        Map<String, Object> st = service.status(id, binding);
        assertEquals("verified", st.get("state"), String.valueOf(st));
        List<?> fields = (List<?>) st.get("fields");
        String[] tokens = fields.stream().map(f -> (String) ((Map<?, ?>) f).get("evidence")).toArray(String[]::new);
        return Arrays.asList(tokens);
    }

    private static JsonNode data(String dob, String policy, Number amount) {
        Map<String, Object> patient = new HashMap<>();
        patient.put("patientDob", dob);
        patient.put("policyNumber", policy);
        patient.put("claimAmount", amount);
        Map<String, Object> root = new HashMap<>();
        root.put("claimantName", "Aarav Mehta");
        root.put("patient", patient);
        return MAPPER.valueToTree(root);
    }

    private static final class StubVerifier implements FieldVerifier {
        boolean done;
        Number billed;
        String requestId;
        String requestIdOverride;
        int jti;

        @NotNull
        public String getId() {
            return "acme-health-records";
        }

        @NotNull
        public String getDisplayName() {
            return "Acme Health Records";
        }

        @NotNull
        public String getIssuer() {
            return "acme-health-records";
        }

        @NotNull
        public String getAudience() {
            return "aem-forms-demo";
        }

        @NotNull
        public List<String> getClaims() {
            return Arrays.asList("birthDate", "policyNumber", "billedAmount");
        }

        @NotNull
        public List<String> getSubjects() {
            return Arrays.asList("self", "patient");
        }

        @NotNull
        public StartResult start(@NotNull String id, @NotNull String title, @NotNull String subject,
            @NotNull List<Map<String, String>> claims, long expiresAt, @Nullable String returnUrl) {
            this.requestId = id;
            this.done = false;
            return new StartResult("vr_" + id, "http://localhost:4100/approve/x");
        }

        @NotNull
        public FetchResult fetch(@NotNull String verifierRequestId) throws java.io.IOException {
            if (!done) {
                return new FetchResult("pending", null);
            }
            String json = "{\"iss\":\"acme-health-records\",\"aud\":\"aem-forms-demo\",\"requestId\":\""
                + (requestIdOverride != null ? requestIdOverride : requestId) + "\",\"jti\":\"j" + (jti++)
                + "\",\"exp\":0,\"outcome\":\"approved\",\"subjectRef\":\"s1\",\"claims\":{"
                + "\"patientDob\":{\"claim\":\"birthDate\",\"status\":\"found\",\"value\":\"1958-03-14\"},"
                + "\"policyNumber\":{\"claim\":\"policyNumber\",\"status\":\"found\",\"value\":\"HLT-5678-2026\"},"
                + "\"claimAmount\":{\"claim\":\"billedAmount\",\"status\":\"found\",\"value\":" + billed + "}}}";
            return new FetchResult("done", json.getBytes(StandardCharsets.UTF_8));
        }
    }
}
