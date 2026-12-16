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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.resource.Resource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.adobe.cq.forms.core.components.internal.verification.VerificationConstants.*;

/**
 * Server side of agent-verified fields:
 * <ol>
 * <li>{@link #start} creates a short-lived challenge bound to the form + fields and a consent request at the
 * verifier.</li>
 * <li>{@link #status} pulls the verifier's signed result, checks iss/aud/requestId/exp/jti and mints one ES256 evidence
 * token per field (value hash, not the value).</li>
 * <li>{@link #decide} is the submission guard: blocked &gt; ask_user &gt; human_review &gt; submitted, plus the
 * Submission Evidence printed in the Submission Evidence Manifest.</li>
 * </ol>
 * Demo only: all state is in memory (single instance, lost on restart).
 */
@Component(service = VerificationService.class, immediate = true)
public class VerificationService {

    private static final Logger LOG = LoggerFactory.getLogger(VerificationService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CHALLENGES = 2000;
    private static final int MAX_MANIFESTS = 500;
    private static final long JTI_RETENTION_MS = 24L * 60 * 60 * 1000;
    static final String EVIDENCE_TYP = "fd-field-evidence";

    @Reference
    private VerifierRegistry registry;

    private final EvidenceSigner signer = new EvidenceSigner();
    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<String, Long> seenVerifierJti = new ConcurrentHashMap<>();
    private final Map<String, Long> usedEvidenceJti = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> manifests = Collections
        .synchronizedMap(new LinkedHashMap<String, Map<String, Object>>() {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest) {
                return size() > MAX_MANIFESTS;
            }
        });
    /** Refused submit attempts per submission reference, shown in the Submission Evidence Manifest. */
    private final Map<String, List<Map<String, Object>>> blockedAttempts = Collections
        .synchronizedMap(new LinkedHashMap<String, List<Map<String, Object>>>() {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, List<Map<String, Object>>> eldest) {
                return size() > MAX_MANIFESTS;
            }
        });
    private final Map<String, String> dorOwners = Collections.synchronizedMap(new LinkedHashMap<String, String>() {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_MANIFESTS;
        }
    });
    private static final String REQ_ATTR_VERIFIED = VerificationService.class.getName() + ".verified";
    private LongSupplier clock = System::currentTimeMillis;

    /** Error returned to the client as {@code {error:{code,message}}}. */
    public static final class VerificationException extends Exception {
        private static final long serialVersionUID = 1L;
        private final int status;
        private final String code;

        public VerificationException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public int getStatus() {
            return status;
        }

        public String getCode() {
            return code;
        }
    }

    private static final class Challenge {
        final String id;
        final String binding;
        final String formPath;
        final List<FieldVerificationRule> rules;
        final Map<String, Object> proposed;
        final FieldVerifier verifier;
        final long expiresAt;
        String verifierRequestId;
        String consentUrl;
        String state = "pending";
        String errorCode;
        List<Map<String, Object>> fields;

        Challenge(String id, String binding, String formPath, List<FieldVerificationRule> rules,
                  Map<String, Object> proposed, FieldVerifier verifier, long expiresAt) {
            this.id = id;
            this.binding = binding;
            this.formPath = formPath;
            this.rules = rules;
            this.proposed = proposed;
            this.verifier = verifier;
            this.expiresAt = expiresAt;
        }
    }

    // ---- test hooks ----
    void setRegistry(VerifierRegistry registry) {
        this.registry = registry;
    }

    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    @NotNull
    public EvidenceSigner getSigner() {
        return signer;
    }

    /**
     * @param form
     *            form container
     * 
     * @return verifiers used by the form
     */
    @NotNull
    public List<Map<String, Object>> describeVerifiers(@NotNull Resource form) {
        return registry.describe(form);
    }

    /**
     * @param form
     *            form container
     * @param rule
     *            field rule
     * 
     * @return authoring problem or null
     */
    @Nullable
    public String problemWith(@NotNull Resource form, @NotNull FieldVerificationRule rule) {
        return registry.problemWith(form, rule);
    }

    /**
     * Starts verification for one or more fields that share a verifier and subject.
     *
     * @param container
     *            form container
     * @param title
     *            form title (shown on the consent page)
     * @param fieldNames
     *            fields to verify; empty means every field with a rule
     * @param proposed
     *            values the agent/user proposed (recorded, compared, never trusted)
     * @param returnUrl
     *            page URL for the consent page's "return" link
     * 
     * @return challenge info for the page runtime (includes the binding secret)
     * 
     * @throws VerificationException
     *             on invalid input or verifier failure
     */
    @NotNull
    public Map<String, Object> start(@NotNull Resource container, @NotNull String title,
        @NotNull List<String> fieldNames, @NotNull Map<String, Object> proposed, @Nullable String returnUrl)
        throws VerificationException {
        List<FieldVerificationRule> all = FieldVerificationRule.collect(container);
        List<FieldVerificationRule> selected = new ArrayList<>();
        for (FieldVerificationRule r : all) {
            if (fieldNames.isEmpty() || fieldNames.contains(r.getFieldName())) {
                selected.add(r);
            }
        }
        if (selected.isEmpty() || (!fieldNames.isEmpty() && selected.size() != fieldNames.size())) {
            throw new VerificationException(400, "UNKNOWN_FIELD", "One or more fields do not require verification.");
        }
        FieldVerificationRule first = selected.get(0);
        String subject = registry.subjectFor(container, first);
        for (FieldVerificationRule r : selected) {
            if (!r.getVerifierId().equals(first.getVerifierId())
                || !registry.subjectFor(container, r).equals(subject)) {
                throw new VerificationException(400, "MIXED_VERIFIERS",
                    "Fields use different verifiers or subjects. Request them separately.");
            }
            String problem = registry.problemWith(container, r);
            if (problem != null) {
                LOG.warn("Verification misconfigured for {}: {}", r.getFieldPath(), problem);
                throw new VerificationException(503, "VERIFIER_NOT_CONFIGURED",
                    "No trusted verifier is available for this field.");
            }
        }
        prune();
        if (challenges.size() >= MAX_CHALLENGES) {
            throw new VerificationException(429, "TOO_MANY_REQUESTS",
                "Too many pending verifications. Try again later.");
        }
        FieldVerifier verifier = registry.get(container, first.getVerifierId());
        if (verifier == null) {
            throw new VerificationException(503, "VERIFIER_NOT_CONFIGURED",
                "No trusted verifier is available for this field.");
        }
        long now = clock.getAsLong();
        Map<String, Object> proposedCopy = new LinkedHashMap<>();
        List<Map<String, String>> claims = new ArrayList<>();
        for (FieldVerificationRule r : selected) {
            Map<String, String> c = new LinkedHashMap<>();
            c.put("fieldId", r.getFieldName());
            c.put("claim", r.getClaim());
            c.put("label", StringUtils.left(r.getLabel(), 120));
            claims.add(c);
            Object p = proposed.get(r.getFieldName());
            if (p != null && !(p instanceof Map) && !(p instanceof List)) {
                proposedCopy.put(r.getFieldName(), StringUtils.left(String.valueOf(p), 200));
            }
        }
        Challenge ch = new Challenge(EvidenceSigner.newId("ch_"), EvidenceSigner.newId("bk_"), container.getPath(),
            selected, proposedCopy, verifier, now + CHALLENGE_TTL_MS);
        try {
            FieldVerifier.StartResult sr = verifier.start(ch.id, title, subject, claims, ch.expiresAt, returnUrl);
            ch.verifierRequestId = sr.getVerifierRequestId();
            ch.consentUrl = sr.getConsentUrl();
        } catch (IOException e) {
            LOG.warn("Verifier {} unavailable: {}", verifier.getId(), e.getMessage());
            throw new VerificationException(502, "VERIFIER_UNAVAILABLE",
                "The verifier could not be reached. Try again.");
        }
        challenges.put(ch.id, ch);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("challengeId", ch.id);
        out.put("binding", ch.binding);
        out.put("state", ch.state);
        out.put("consentUrl", ch.consentUrl);
        out.put("expiresAt", Instant.ofEpochMilli(ch.expiresAt).toString());
        out.put("verifier", verifier.getDisplayName());
        List<String> names = new ArrayList<>();
        selected.forEach(r -> names.add(r.getFieldName()));
        out.put("fields", names);
        return out;
    }

    /**
     * Returns the challenge state; pulls and checks the verifier result once it is ready.
     *
     * @param challengeId
     *            challenge id
     * @param binding
     *            binding secret returned by {@link #start}
     * 
     * @return state, and per-field values + evidence tokens once verified
     * 
     * @throws VerificationException
     *             if unknown or not owned by the caller
     */
    @NotNull
    public Map<String, Object> status(@Nullable String challengeId, @Nullable String binding)
        throws VerificationException {
        Challenge ch = challengeId == null ? null : challenges.get(challengeId);
        if (ch == null || !EvidenceSigner.safeEquals(ch.binding, binding)) {
            throw new VerificationException(404, "UNKNOWN_CHALLENGE", "No such verification request.");
        }
        synchronized (ch) {
            if ("pending".equals(ch.state)) {
                poll(ch);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("challengeId", ch.id);
            out.put("state", ch.state);
            if (ch.errorCode != null) {
                out.put("code", ch.errorCode);
            }
            if ("expired".equals(ch.state)) {
                out.put("nextStep", "The approval link expired. Call request_verification again.");
            }
            if (ch.fields != null) {
                out.put("fields", ch.fields);
            }
            return out;
        }
    }

    private void poll(Challenge ch) {
        long now = clock.getAsLong();
        if (now > ch.expiresAt) {
            ch.state = "expired";
            return;
        }
        FieldVerifier.FetchResult fr;
        try {
            fr = ch.verifier.fetch(ch.verifierRequestId);
        } catch (IOException e) {
            LOG.warn("Verifier result rejected for challenge: {}", e.getMessage());
            if (StringUtils.contains(e.getMessage(), "signature")) {
                fail(ch, "PROOF_INVALID");
            }
            return;
        }
        if ("expired".equals(fr.getState())) {
            ch.state = "expired";
            return;
        }
        if (!"done".equals(fr.getState())) {
            return;
        }
        Map<String, Object> p;
        try {
            p = MAPPER.readValue(fr.getVerifiedPayload(), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (IOException e) {
            fail(ch, "PROOF_INVALID");
            return;
        }
        String jti = str(p.get("jti"));
        long exp = num(p.get("exp"));
        if (!ch.verifier.getIssuer().equals(p.get("iss")) || !ch.verifier.getAudience().equals(p.get("aud"))
            || !ch.id.equals(p.get("requestId")) || StringUtils.isBlank(jti) || (exp > 0 && exp * 1000 < now)) {
            fail(ch, "PROOF_INVALID");
            return;
        }
        if (seenVerifierJti.putIfAbsent(jti, now) != null) {
            fail(ch, CODE_REPLAY_DETECTED);
            return;
        }
        if (!"approved".equals(p.get("outcome"))) {
            ch.state = "denied";
            return;
        }
        Object claimsObj = p.get("claims");
        Map<?, ?> claims = claimsObj instanceof Map ? (Map<?, ?>) claimsObj : Collections.emptyMap();
        List<Map<String, Object>> fields = new ArrayList<>();
        for (FieldVerificationRule r : ch.rules) {
            Object c = claims.get(r.getFieldName());
            Map<?, ?> claim = c instanceof Map ? (Map<?, ?>) c : Collections.emptyMap();
            boolean found = "found".equals(claim.get("status"));
            Object value = claim.get("value");
            String normalized = ValueNormalizer.normalize(r.getValueType(), value);
            if (found && (normalized == null || value instanceof Map || value instanceof List)) {
                found = false;
            }
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("typ", EVIDENCE_TYP);
            ev.put("form", ch.formPath);
            ev.put("field", r.getFieldName());
            ev.put("claim", r.getClaim());
            ev.put("verifier", ch.verifier.getId());
            ev.put("iss", ch.verifier.getIssuer());
            ev.put("status", found ? "verified" : "not_found");
            if (found) {
                ev.put("valueHash", EvidenceSigner.sha256Hex(normalized));
            }
            ev.put("subjectRef", str(p.get("subjectRef")));
            ev.put("ch", ch.id);
            ev.put("verifierJti", jti);
            ev.put("jti", EvidenceSigner.newId("ev_").substring(0, 40));
            ev.put("iat", now);
            ev.put("exp", now + EVIDENCE_TTL_MS);

            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", r.getFieldName());
            f.put("status", found ? "verified" : "not_found");
            if (found) {
                f.put("value", value);
            }
            Object proposed = ch.proposed.get(r.getFieldName());
            if (proposed != null) {
                f.put("proposedValue", proposed);
                f.put("mismatch", found && !normalized.equals(ValueNormalizer.normalize(r.getValueType(), proposed)));
            }
            f.put("verifier", ch.verifier.getDisplayName());
            f.put("verifiedAt", Instant.ofEpochMilli(now).toString());
            f.put("expiresAt", Instant.ofEpochMilli(now + EVIDENCE_TTL_MS).toString());
            f.put("evidence", signer.sign(ev));
            fields.add(f);
        }
        ch.fields = fields;
        ch.state = "verified";
    }

    private static void fail(Challenge ch, String code) {
        ch.state = "failed";
        ch.errorCode = code;
    }

    /**
     * Submission guard + Submission Evidence Manifest.
     *
     * @param container
     *            form container
     * @param data
     *            submitted form data
     * @param evidenceTokens
     *            evidence tokens from the page runtime
     * @param declaredOrigins
     *            client-declared value origins (recorded, not trusted)
     * @param commit
     *            true when called from the real submit: consumes evidence and stores the manifest
     * @param submissionRef
     *            client reference for later manifest retrieval
     * 
     * @return {decision, reasons, manifest}
     */
    @NotNull
    public Map<String, Object> decide(@NotNull Resource container, @Nullable JsonNode data,
        @NotNull List<String> evidenceTokens, @Nullable Map<String, Object> declaredOrigins, boolean commit,
        @Nullable String submissionRef) {
        return decide(container, data, evidenceTokens, declaredOrigins, null, commit, submissionRef);
    }

    /**
     * Same as {@link #decide(Resource, JsonNode, List, Map, boolean, String)} with client context for the Submission
     * Evidence.
     *
     * @param container
     *            form container
     * @param data
     *            submitted form data
     * @param evidenceTokens
     *            evidence tokens from the page runtime
     * @param declaredOrigins
     *            client-declared value origins per field (recorded, not trusted)
     * @param clientContext
     *            browser-reported {@code fields} evidence, {@code aiAgent} flag and {@code events}
     * @param commit
     *            true when called from the real submit
     * @param submissionRef
     *            client reference for later manifest retrieval
     * 
     * @return {decision, reasons, manifest}
     */
    @NotNull
    public Map<String, Object> decide(@NotNull Resource container, @Nullable JsonNode data,
        @NotNull List<String> evidenceTokens, @Nullable Map<String, Object> declaredOrigins,
        @Nullable JsonNode clientContext, boolean commit, @Nullable String submissionRef) {
        long now = clock.getAsLong();
        Map<String, Map<String, Object>> byField = new LinkedHashMap<>();
        for (String t : evidenceTokens) {
            Map<String, Object> ev = signer.verify(t);
            if (ev != null && EVIDENCE_TYP.equals(ev.get("typ")) && container.getPath().equals(ev.get("form"))) {
                byField.put(str(ev.get("field")), ev);
            }
        }
        List<Map<String, Object>> reasons = new ArrayList<>();
        List<Map<String, Object>> fieldRecords = new ArrayList<>();
        List<String> toConsume = new ArrayList<>();
        boolean blocked = false;
        boolean ask = false;
        boolean review = false;
        for (FieldVerificationRule r : FieldVerificationRule.collect(container)) {
            Map<String, Object> ev = byField.get(r.getFieldName());
            JsonNode valueNode = findValue(data, r.getFieldName());
            Object submitted = valueNode == null || valueNode.isNull() ? null
                : valueNode.isNumber() ? valueNode.numberValue() : valueNode.asText();
            String normalized = ValueNormalizer.normalize(r.getValueType(), submitted);
            // People may type verified fields themselves: missing, expired or edited evidence is recorded as
            // "not verified" in the evidence manifest instead of blocking the submission.
            String assurance;
            if (ev == null) {
                assurance = normalized == null ? "none" : ASSURANCE_SELF_ENTERED;
            } else if (num(ev.get("exp")) < now) {
                assurance = "expired";
            } else if (commit && usedEvidenceJti.containsKey(str(ev.get("jti")))) {
                assurance = "replayed";
                blocked = true;
                reasons.add(reason(r, CODE_REPLAY_DETECTED, "this verification was already used for a submission."));
            } else if ("not_found".equals(ev.get("status"))) {
                assurance = "not_found";
                review = true;
                toConsume.add(str(ev.get("jti")));
                reasons.add(
                    reason(r, CODE_CLAIM_NOT_AVAILABLE, "the verifier has no record. Sent to a human reviewer."));
            } else if (normalized == null
                || !EvidenceSigner.safeEquals(EvidenceSigner.sha256Hex(normalized), str(ev.get("valueHash")))) {
                assurance = "changed";
            } else {
                assurance = "verified";
                toConsume.add(str(ev.get("jti")));
                Double limit = r.getReviewAbove();
                if (limit != null && "number".equals(r.getValueType()) && Double.parseDouble(normalized) > limit) {
                    review = true;
                    reasons.add(reason(r, CODE_HIGH_VALUE, "amount is above the review threshold."));
                }
            }
            Map<String, Object> fr = new LinkedHashMap<>();
            fr.put("field", r.getFieldName());
            fr.put("label", r.getLabel());
            fr.put("value", submitted);
            fr.put("origin", "verified".equals(assurance) ? "backendVerified" : "unverified");
            fr.put("assurance", assurance);
            fr.put("verifier", r.getVerifierId());
            FieldVerifier fv = registry == null ? null : registry.get(container, r.getVerifierId());
            fr.put("verifierName", fv == null ? r.getVerifierId() : fv.getDisplayName());
            fr.put("claim", r.getClaim());
            if (ev != null) {
                fr.put("evidenceRef", ev.get("jti"));
                fr.put("verifierRef", ev.get("verifierJti"));
                fr.put("subjectRef", ev.get("subjectRef"));
                fr.put("verifiedAt", Instant.ofEpochMilli(num(ev.get("iat"))).toString());
            }
            fieldRecords.add(fr);
        }
        boolean[] flags = new boolean[2];
        List<Map<String, Object>> evidence = evidence(container, data, fieldRecords, declaredOrigins,
            clientContext == null ? null : clientContext.path("fields"), reasons, flags);
        ask |= flags[0];
        review |= flags[1];
        String decision = blocked ? DECISION_BLOCKED
            : ask ? DECISION_ASK_USER : review ? DECISION_HUMAN_REVIEW : DECISION_SUBMITTED;
        String ref = StringUtils.isNotBlank(submissionRef) && submissionRef.matches("[\\w-]{8,80}") ? submissionRef
            : EvidenceSigner.newId("sub_").substring(0, 40);

        boolean accepted = DECISION_SUBMITTED.equals(decision) || DECISION_HUMAN_REVIEW.equals(decision);
        if (commit && !accepted) {
            recordBlockedAttempt(ref, now, decision, reasons);
        }

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("recordType", "submission-evidence-manifest");
        manifest.put("version", 1);
        manifest.put("formPath", container.getPath());
        manifest.put("submissionRef", ref);
        manifest.put("decision", decision);
        manifest.put("reasons", reasons);
        manifest.put("decidedAt", Instant.ofEpochMilli(now).toString());
        manifest.put("final", commit);
        manifest.put("verifiedFields", fieldRecords);
        if (declaredOrigins != null && !declaredOrigins.isEmpty()) {
            Map<String, Object> origins = new LinkedHashMap<>();
            declaredOrigins.entrySet().stream().limit(200).forEach(e -> origins.put(StringUtils.left(e.getKey(), 80),
                StringUtils.left(String.valueOf(e.getValue()), 40)));
            manifest.put("declaredOrigins", origins);
        }
        manifest.put("evidence", evidence);
        List<Map<String, Object>> blockedBefore = blockedAttempts.get(ref);
        manifest.put("blockedAttempts", blockedBefore == null ? Collections.emptyList() : blockedBefore);
        if (clientContext != null) {
            manifest.put("aiAgentDeclared", clientContext.path("aiAgent").asBoolean(false));
            List<Map<String, Object>> events = new ArrayList<>();
            for (JsonNode e : clientContext.path("events")) {
                if (events.size() >= 50) {
                    break;
                }
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", StringUtils.left(e.path("type").asText(""), 60));
                ev.put("field", StringUtils.left(e.path("field").asText(""), 80));
                ev.put("at", StringUtils.left(e.path("at").asText(""), 40));
                events.add(ev);
            }
            manifest.put("clientEvents", events);
        }
        Map<String, Object> trust = new LinkedHashMap<>();
        trust.put("verified", "server-attested from verifier evidence");
        trust.put("empty, calculated, default, entered", "server-observed");
        trust.put("blockedAttempts", "server-observed submit attempts refused by the guard");
        trust.put("origin, sourceRef, confidence, firstValue, review (when present)", "reported by the browser");
        trust.put("aiAgentDeclared, clientEvents", "reported by the browser");
        manifest.put("trust", trust);

        Map<String, Object> record = new LinkedHashMap<>();
        record.put("manifest", manifest);

        if (commit && accepted) {
            toConsume.forEach(j -> usedEvidenceJti.put(j, now));
            manifests.put(ref, record);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decision", decision);
        out.put("accepted", accepted);
        out.put("reasons", reasons);
        out.put("submissionRef", ref);
        out.put("manifest", record);
        return out;
    }

    private void recordBlockedAttempt(String ref, long now, String decision, List<Map<String, Object>> reasons) {
        Map<String, Object> attempt = new LinkedHashMap<>();
        attempt.put("at", Instant.ofEpochMilli(now).toString());
        attempt.put("decision", decision);
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> r : reasons) {
            codes.add(r.get("field") + ":" + r.get("code"));
        }
        attempt.put("reasons", codes);
        List<Map<String, Object>> list = blockedAttempts.computeIfAbsent(ref,
            k -> Collections.synchronizedList(new ArrayList<>()));
        if (list.size() < 20) {
            list.add(attempt);
        }
    }

    /**
     * Submission Evidence: one line per form field with its value and where it came from. Verified values come from the
     * server; origin, source, confidence, first value and review state are reported by the browser. Adds "ask the user"
     * for unresolved source conflicts and "human review" for low-confidence values nobody edited.
     */
    private static List<Map<String, Object>> evidence(Resource container, @Nullable JsonNode data,
        List<Map<String, Object>> verifiedRecords, @Nullable Map<String, Object> declared,
        @Nullable JsonNode client, List<Map<String, Object>> reasons, boolean[] askAndReview) {
        Map<String, Map<String, Object>> verified = new LinkedHashMap<>();
        verifiedRecords.forEach(r -> verified.put(String.valueOf(r.get("field")), r));
        Map<String, String> fields = new LinkedHashMap<>();
        Map<String, Resource> fieldResources = new LinkedHashMap<>();
        collectFields(container, fields, fieldResources, 0);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, String> f : fields.entrySet()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("field", f.getKey());
            line.put("label", f.getValue());
            Map<String, Object> v = verified.get(f.getKey());
            JsonNode node = findValue(data, f.getKey());
            String value = node == null || node.isNull() ? "" : node.isValueNode() ? node.asText() : node.toString();
            line.put("value", StringUtils.left(value, 200));
            JsonNode c = client == null ? null : client.get(f.getKey());
            if (v != null) {
                line.put("category", "verified".equals(v.get("assurance")) ? "verified" : "unverified");
                line.put("assurance", v.get("assurance"));
                if (!"verified".equals(v.get("assurance")) && c != null && c.isObject()) {
                    putText(line, "reportedOrigin", c.path("origin"));
                }
                line.put("source", v.get("verifierName"));
                line.put("at", v.get("verifiedAt"));
                line.put("trust", "server-attested");
            } else if (value.isEmpty()) {
                line.put("category", "empty");
                line.put("trust", "server-observed");
            } else if (c != null && c.isObject() && CLIENT_ORIGINS.contains(c.path("origin").asText())) {
                clientLine(line, c, value, fieldResources.get(f.getKey()), reasons, askAndReview);
            } else {
                Object d = declared == null ? null : declared.get(f.getKey());
                String dc = d == null ? "" : String.valueOf(d);
                if (RECEIPT_DECLARED.contains(dc)) {
                    line.put("category", dc);
                    line.put("trust", "client-declared");
                } else {
                    line.put("category", serverCategory(fieldResources.get(f.getKey()), value));
                    line.put("trust", "server-observed");
                }
            }
            out.add(line);
        }
        return out;
    }

    private static final List<String> CLIENT_ORIGINS = java.util.Arrays.asList("directInput", "assistant",
        "documentExtraction", "profileLookup", "ruleDerived");

    private static void clientLine(Map<String, Object> line, JsonNode c, String value, @Nullable Resource field,
        List<Map<String, Object>> reasons, boolean[] askAndReview) {
        String label = String.valueOf(line.get("label"));
        line.put("category", c.path("origin").asText());
        line.put("trust", "reported by the browser");
        putText(line, "source", c.path("sourceRef"));
        putText(line, "firstValue", c.path("firstValue"));
        putText(line, "review", c.path("review"));
        putText(line, "at", c.path("at"));
        Double confidence = c.path("confidence").isNumber() ? c.path("confidence").asDouble() : null;
        if (confidence != null) {
            line.put("confidence", confidence);
        }
        List<String> candidates = new ArrayList<>();
        c.path("conflict").path("values").forEach(n -> {
            String s = StringUtils.left(n.asText(), 80);
            if (!candidates.contains(s) && candidates.size() < 5) {
                candidates.add(s);
            }
        });
        if (candidates.size() > 1) {
            boolean resolved = c.path("conflict").path("resolved").asBoolean(false);
            line.put("conflict", candidates);
            line.put("conflictResolved", resolved);
            if (!resolved) {
                askAndReview[0] = true;
                reasons.add(fieldReason(line, CODE_SOURCE_CONFLICT, label + ": sources disagree ("
                    + String.join(" vs ", candidates) + "). Ask the person which value to use."));
            }
        }
        Double min = field == null ? null : field.getValueMap().get(FD_MIN_CONFIDENCE, Double.class);
        if (confidence != null && min != null && confidence < min
            && !"user_reviewed_modified".equals(line.get("review")) && !value.isEmpty()) {
            askAndReview[1] = true;
            reasons.add(fieldReason(line, CODE_LOW_CONFIDENCE, label + ": extraction confidence " + confidence
                + " is below " + min + ". Sent to a human reviewer."));
        }
    }

    private static void putText(Map<String, Object> line, String key, JsonNode n) {
        if (n.isValueNode() && !n.asText().isEmpty()) {
            line.put(key, StringUtils.left(n.asText(), 200));
        }
    }

    private static Map<String, Object> fieldReason(Map<String, Object> line, String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", line.get("field"));
        m.put("code", code);
        m.put("message", msg);
        return m;
    }

    private static final List<String> RECEIPT_DECLARED = java.util.Arrays.asList("prefilled", "calculated", "default",
        "agentEntered", "userTyped");

    /** calculated (has a value rule), default (equals the authored default) or entered (person or assistant). */
    private static String serverCategory(@Nullable Resource field, String value) {
        if (field == null) {
            return "entered";
        }
        Resource rules = field.getChild("fd:rules");
        if (rules != null && rules.getValueMap().containsKey("value")) {
            return "calculated";
        }
        Object def = field.getValueMap().get("default");
        if (def instanceof Object[]) {
            def = ((Object[]) def).length > 0 ? ((Object[]) def)[0] : null;
        }
        return def != null && String.valueOf(def).equals(value) ? "default" : "entered";
    }

    private static void collectFields(Resource parent, Map<String, String> out, Map<String, Resource> res, int depth) {
        if (depth > 20 || out.size() > 500) {
            return;
        }
        for (Resource c : parent.getChildren()) {
            String n = c.getName();
            if (n.startsWith("fd:") || n.startsWith("cq:") || n.startsWith("jcr:")) {
                continue;
            }
            String name = c.getValueMap().get("name", String.class);
            String type = c.getValueMap().get("fieldType", "");
            if (name != null && !type.isEmpty()
                && !java.util.Arrays.asList("panel", "button", "plain-text", "form", "image").contains(type)) {
                out.putIfAbsent(name, c.getValueMap().get("jcr:title", name));
                res.putIfAbsent(name, c);
            }
            collectFields(c, out, res, depth + 1);
        }
    }

    /**
     * Reads the HttpOnly binding cookie set by the redirect sign-in.
     *
     * @param request
     *            request
     * 
     * @return {challengeId, binding} or null
     */
    @Nullable
    public static String[] bindingCookie(@Nullable HttpServletRequest request) {
        Cookie[] cookies = request == null ? null : request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (BINDING_COOKIE.equals(c.getName()) && c.getValue() != null
                && c.getValue().matches("[\\w-]{8,100}\\.[\\w-]{8,100}")) {
                return new String[] { StringUtils.substringBefore(c.getValue(), "."),
                    StringUtils.substringAfter(c.getValue(), ".") };
            }
        }
        return null;
    }

    /**
     * Verified fields for the browser that holds the binding cookie (empty when none). Cached per request.
     *
     * @param request
     *            request
     * 
     * @return field name to {name, status, value, verifier, evidence}
     */
    @NotNull
    @SuppressWarnings("unchecked")
    public Map<String, Map<String, Object>> verifiedFields(@Nullable HttpServletRequest request) {
        if (request == null) {
            return Collections.emptyMap();
        }
        Object cached = request.getAttribute(REQ_ATTR_VERIFIED);
        if (cached instanceof Map) {
            return (Map<String, Map<String, Object>>) cached;
        }
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        String[] c = bindingCookie(request);
        if (c != null) {
            try {
                Map<String, Object> st = status(c[0], c[1]);
                Object fields = st.get("fields");
                if ("verified".equals(st.get("state")) && fields instanceof List) {
                    for (Object f : (List<Object>) fields) {
                        Map<String, Object> m = (Map<String, Object>) f;
                        out.put(str(m.get("name")), m);
                    }
                }
            } catch (VerificationException e) {
                LOG.debug("Stale verification cookie: {}", e.getCode());
            }
        }
        request.setAttribute(REQ_ATTR_VERIFIED, out);
        return out;
    }

    /**
     * Lets only the browser that submitted download the Submission Evidence Manifest.
     *
     * @param ref
     *            submission reference
     * @param binding
     *            binding secret from the cookie
     */
    public void allowDor(@NotNull String ref, @NotNull String binding) {
        dorOwners.put(ref, binding);
    }

    /**
     * @param ref
     *            submission reference (challenge id from the cookie)
     * @param binding
     *            binding secret from the cookie
     * 
     * @return manifest or null when not owned by the caller
     */
    @Nullable
    public Map<String, Object> getDor(@Nullable String ref, @Nullable String binding) {
        String owner = ref == null ? null : dorOwners.get(ref);
        return owner != null && EvidenceSigner.safeEquals(owner, binding) ? manifests.get(ref) : null;
    }

    /**
     * @param ref
     *            submission reference
     * 
     * @return stored manifest or null
     */
    @Nullable
    public Map<String, Object> getManifest(@Nullable String ref) {
        return ref == null ? null : manifests.get(ref);
    }

    private static Map<String, Object> reason(FieldVerificationRule r, String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", r.getFieldName());
        m.put("code", code);
        m.put("message", r.getLabel() + ": " + msg);
        return m;
    }

    @Nullable
    static JsonNode findValue(@Nullable JsonNode node, @NotNull String name) {
        if (node == null) {
            return null;
        }
        if (node.isObject()) {
            JsonNode direct = node.get(name);
            if (direct != null && (direct.isValueNode())) {
                return direct;
            }
            Iterator<JsonNode> it = node.elements();
            while (it.hasNext()) {
                JsonNode found = findValue(it.next(), name);
                if (found != null) {
                    return found;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                JsonNode found = findValue(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void prune() {
        long now = clock.getAsLong();
        challenges.values().removeIf(c -> now > c.expiresAt + EVIDENCE_TTL_MS);
        seenVerifierJti.values().removeIf(t -> now > t + JTI_RETENTION_MS);
        usedEvidenceJti.values().removeIf(t -> now > t + JTI_RETENTION_MS);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long num(Object o) {
        return o instanceof Number ? ((Number) o).longValue() : 0L;
    }
}
