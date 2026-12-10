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

/**
 * Constants for agent-verified fields (demo / hackathon feature).
 */
public final class VerificationConstants {

    private VerificationConstants() {}

    /** Child node on a field that holds its verification rule; also the exported property name. */
    public static final String FD_VERIFICATION = "fd:verification";
    /** Form-level exported property describing the verification service endpoints. */
    public static final String FD_VERIFICATION_SERVICE = "fd:verificationService";
    /** Form-level exported property pointing agents to the discovery documents. */

    public static final String PN_REQUIRED = "required";
    public static final String PN_VERIFIER = "verifier";
    public static final String PN_CLAIM = "claim";
    public static final String PN_SUBJECT = "subject";
    public static final String PN_REVIEW_ABOVE = "reviewAbove";
    /** Field dialog checkbox; {@code false} switches verification off without deleting the settings. */
    public static final String PN_ENABLED = "enabled";
    /** Form container property: name of the verifier cloud configuration (settings/cloudconfigs/fd-verification). */
    public static final String PN_VERIFICATION_CONFIG = "fd:verificationConfig";
    public static final String CLOUDCONFIG_BUCKET = "settings/cloudconfigs";
    public static final String CLOUDCONFIG_PREFIX = "fd-verification/";
    /** HttpOnly cookie that binds a redirect-based verification to the browser that started it. */
    public static final String BINDING_COOKIE = "fdv-binding";

    public static final String SELECTOR_VERIFY = "fdverify";

    /** Key used inside the submit metadata to carry evidence tokens. */
    public static final String SUBMIT_METADATA_KEY = "fdVerification";
    public static final String SUBMIT_PATH_PREFIX = "/adobe/forms/af/submit/";

    public static final long CHALLENGE_TTL_MS = 15L * 60 * 1000;
    public static final long EVIDENCE_TTL_MS = 15L * 60 * 1000;

    public static final String DECISION_SUBMITTED = "submitted";
    public static final String DECISION_HUMAN_REVIEW = "human_review";
    public static final String DECISION_ASK_USER = "ask_user";
    public static final String DECISION_BLOCKED = "blocked";

    public static final String CODE_VERIFICATION_REQUIRED = "VERIFICATION_REQUIRED";
    public static final String CODE_EVIDENCE_EXPIRED = "EVIDENCE_EXPIRED";
    public static final String CODE_VALUE_CHANGED = "VALUE_CHANGED_AFTER_VERIFICATION";
    public static final String CODE_CLAIM_NOT_AVAILABLE = "CLAIM_NOT_AVAILABLE";
    public static final String CODE_HIGH_VALUE = "HIGH_VALUE";
    public static final String CODE_REPLAY_DETECTED = "REPLAY_DETECTED";
    public static final String CODE_MISSING_VALUE = "MISSING_VALUE";
    public static final String CODE_SOURCE_CONFLICT = "SOURCE_CONFLICT";
    public static final String CODE_LOW_CONFIDENCE = "LOW_CONFIDENCE";
    /** Field property: values extracted with lower confidence (0..1) and not edited by the person go to a human. */
    public static final String FD_MIN_CONFIDENCE = "fd:minConfidence";
}
