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
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Service provider interface for a trusted data verifier (e.g. DigiLocker, an insurer's records API). The verifier
 * holds the real data; AEM asks it to attest a claim after the user approves.
 */
public interface FieldVerifier {

    /** @return stable id referenced from {@code fd:verification/verifier} */
    @NotNull
    String getId();

    /** @return human readable name */
    @NotNull
    String getDisplayName();

    /** @return expected {@code iss} of signed results */
    @NotNull
    String getIssuer();

    /** @return expected {@code aud} of signed results (this AEM deployment) */
    @NotNull
    String getAudience();

    /** @return claims (attributes) this verifier can attest */
    @NotNull
    List<String> getClaims();

    /** @return subjects this verifier supports */
    @NotNull
    List<String> getSubjects();

    /**
     * Creates a consent request at the verifier.
     *
     * @param requestId
     *            AEM challenge id; must come back in the signed result
     * @param title
     *            form title shown on the consent page
     * @param subject
     *            whose record
     * @param claims
     *            list of {fieldId, claim, label}
     * @param expiresAt
     *            epoch millis
     * @param returnUrl
     *            optional URL the consent page links back to
     * @return verifier request handle
     * @throws IOException
     *             when the verifier is unreachable or rejects the request
     */
    @NotNull
    StartResult start(@NotNull String requestId, @NotNull String title, @NotNull String subject,
        @NotNull List<Map<String, String>> claims, long expiresAt, @Nullable String returnUrl) throws IOException;

    /**
     * Pulls the result. Implementations must verify the signature and return only verified payload bytes.
     *
     * @param verifierRequestId
     *            id from {@link StartResult}
     * @return result
     * @throws IOException
     *             on transport failure or invalid signature
     */
    @NotNull
    FetchResult fetch(@NotNull String verifierRequestId) throws IOException;

    /** Handle of a verifier-side consent request. */
    final class StartResult {
        private final String verifierRequestId;
        private final String consentUrl;

        public StartResult(String verifierRequestId, String consentUrl) {
            this.verifierRequestId = verifierRequestId;
            this.consentUrl = consentUrl;
        }

        public String getVerifierRequestId() {
            return verifierRequestId;
        }

        public String getConsentUrl() {
            return consentUrl;
        }
    }

    /** Result pulled from the verifier. */
    final class FetchResult {
        private final String state;
        private final byte[] verifiedPayload;

        public FetchResult(String state, byte[] verifiedPayload) {
            this.state = state;
            this.verifiedPayload = verifiedPayload == null ? null : verifiedPayload.clone();
        }

        /** @return pending | expired | done */
        public String getState() {
            return state;
        }

        /** @return signature-verified payload JSON (only when state is done) */
        public byte[] getVerifiedPayload() {
            return verifiedPayload == null ? null : verifiedPayload.clone();
        }
    }
}
