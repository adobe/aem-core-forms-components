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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ValueMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Verification rule authored on a field as a {@code fd:verification} child node:
 *
 * <pre>
 * fd:verification
 *   required    = true
 *   verifier    = "acme-health-records"   (id of an OSGi-configured verifier)
 *   claim       = "birthDate"             (attribute the verifier can attest)
 *   subject     = "patient"               (whose record)
 *   reviewAbove = 100000                  (optional, numeric fields: route to human review above this)
 * </pre>
 */
public final class FieldVerificationRule {

    private final String fieldName;
    private final String label;
    private final String fieldPath;
    private final String valueType;
    private final boolean required;
    private final String verifierId;
    private final String claim;
    private final String subject;
    private final Double reviewAbove;

    FieldVerificationRule(String fieldName, String label, String fieldPath, String valueType, boolean required,
                          String verifierId, String claim, String subject, Double reviewAbove) {
        this.fieldName = fieldName;
        this.label = label;
        this.fieldPath = fieldPath;
        this.valueType = valueType;
        this.required = required;
        this.verifierId = verifierId;
        this.claim = claim;
        this.subject = subject;
        this.reviewAbove = reviewAbove;
    }

    /**
     * Reads the rule from a field resource.
     *
     * @param field
     *            field resource
     * 
     * @return the rule or {@code null} if the field has no complete {@code fd:verification} child
     */
    @Nullable
    public static FieldVerificationRule fromResource(@Nullable Resource field) {
        if (field == null) {
            return null;
        }
        Resource child = field.getChild(VerificationConstants.FD_VERIFICATION);
        if (child == null) {
            return null;
        }
        ValueMap vm = child.getValueMap();
        if (!vm.get(VerificationConstants.PN_ENABLED, Boolean.TRUE)) {
            return null;
        }
        ValueMap fvm = field.getValueMap();
        String name = fvm.get("name", String.class);
        String verifier = StringUtils.defaultIfBlank(vm.get(VerificationConstants.PN_VERIFIER, String.class),
            formVerifierConfig(field));
        String claim = vm.get(VerificationConstants.PN_CLAIM, String.class);
        if (StringUtils.isAnyBlank(name, verifier, claim)) {
            return null;
        }
        return new FieldVerificationRule(name, fvm.get("jcr:title", name), field.getPath(), valueTypeOf(fvm),
            vm.get(VerificationConstants.PN_REQUIRED, Boolean.TRUE), verifier, claim,
            vm.get(VerificationConstants.PN_SUBJECT, String.class),
            vm.get(VerificationConstants.PN_REVIEW_ABOVE, Double.class));
    }

    /** The form's verifier cloud configuration name ({@code fd:verificationConfig} on the nearest ancestor). */
    @Nullable
    private static String formVerifierConfig(Resource field) {
        Resource r = field.getParent();
        for (int i = 0; r != null && i < 30; i++, r = r.getParent()) {
            String name = r.getValueMap().get(VerificationConstants.PN_VERIFICATION_CONFIG, String.class);
            if (StringUtils.isNotBlank(name)) {
                return name;
            }
        }
        return null;
    }

    /**
     * Collects all verification rules below a form container. Fragments are not traversed (demo limitation).
     *
     * @param container
     *            form container resource
     * 
     * @return rules in document order
     */
    @NotNull
    public static List<FieldVerificationRule> collect(@Nullable Resource container) {
        List<FieldVerificationRule> rules = new ArrayList<>();
        if (container != null) {
            collectInto(container, rules, 0);
        }
        return rules;
    }

    private static void collectInto(Resource parent, List<FieldVerificationRule> rules, int depth) {
        if (depth > 20) {
            return;
        }
        for (Resource child : parent.getChildren()) {
            String n = child.getName();
            if (n.startsWith("fd:") || n.startsWith("cq:") || n.startsWith("jcr:")) {
                continue;
            }
            FieldVerificationRule rule = fromResource(child);
            if (rule != null) {
                rules.add(rule);
            }
            collectInto(child, rules, depth + 1);
        }
    }

    private static String valueTypeOf(ValueMap fvm) {
        String type = fvm.get("type", String.class);
        String fieldType = fvm.get("fieldType", "");
        if ("number".equals(type) || "integer".equals(type) || "number-input".equals(fieldType)) {
            return "number";
        }
        if ("date-input".equals(fieldType) || "date".equals(fvm.get("format", String.class))) {
            return "date";
        }
        return "string";
    }

    /**
     * @param verifierName
     *            display name of the verifier, if known
     * 
     * @return the JSON object exported to the runtime as {@code properties["fd:verification"]}
     */
    @NotNull
    public Map<String, Object> toExportMap(@Nullable String verifierName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("required", required);
        m.put("verifier", verifierId);
        if (verifierName != null) {
            m.put("verifierName", verifierName);
        }
        m.put("claim", claim);
        m.put("subject", getSubject());
        m.put("mode", "agent-must-verify");
        m.put("agentWritable", false);
        m.put("userWritable", true);
        m.put("how", "Do not type this value. Call request_verification: it asks the person to approve in their "
            + "digital wallet and fills the verified value. People may type it themselves; then it is recorded as "
            + "self-entered and not verified.");
        if (reviewAbove != null) {
            m.put("reviewAbove", reviewAbove);
        }
        return m;
    }

    public String getFieldName() {
        return fieldName;
    }

    public String getLabel() {
        return label;
    }

    public String getFieldPath() {
        return fieldPath;
    }

    public String getValueType() {
        return valueType;
    }

    public boolean isRequired() {
        return required;
    }

    public String getVerifierId() {
        return verifierId;
    }

    public String getClaim() {
        return claim;
    }

    public String getSubject() {
        return StringUtils.defaultIfBlank(subject, "subject");
    }

    /** @return true when the author set the subject on the field; otherwise the verifier's default applies */
    public boolean isSubjectSet() {
        return StringUtils.isNotBlank(subject);
    }

    @Nullable
    public Double getReviewAbove() {
        return reviewAbove;
    }
}
