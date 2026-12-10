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

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ES256 (ECDSA P-256, SHA-256) signer for evidence tokens and the submission evidence manifest.
 * <p>
 * Signs raw payload bytes (JWS-style), so there is no canonical-JSON problem between producers and verifiers. Token
 * format: {@code base64url(payload) + "." + base64url(DER signature)}.
 * <p>
 * Demo only: the key pair is generated at activation and lives in memory. Production would use a KMS/HSM key.
 */
public final class EvidenceSigner {

    static final String ALG = "SHA256withECDSA";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_DEC = Base64.getUrlDecoder();

    private final KeyPair keyPair;

    public EvidenceSigner() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            this.keyPair = g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("EC P-256 not available", e);
        }
    }

    /** @return public key as base64 SPKI DER */
    @NotNull
    public String getPublicKeySpki() {
        return Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
    }

    /**
     * @param payload
     *            JSON-serialisable map
     * @return compact token {@code payload.signature}
     */
    @NotNull
    public String sign(@NotNull Map<String, Object> payload) {
        try {
            byte[] bytes = MAPPER.writeValueAsBytes(payload);
            Signature s = Signature.getInstance(ALG);
            s.initSign(keyPair.getPrivate());
            s.update(bytes);
            return B64URL.encodeToString(bytes) + "." + B64URL.encodeToString(s.sign());
        } catch (JsonProcessingException | GeneralSecurityException e) {
            throw new IllegalStateException("signing failed", e);
        }
    }

    /**
     * Verifies a token produced by {@link #sign(Map)}. Never throws: fails closed.
     *
     * @param token
     *            compact token
     * @return payload or {@code null} if malformed or the signature is invalid
     */
    @Nullable
    public Map<String, Object> verify(@Nullable String token) {
        if (token == null || token.length() > 16_384) {
            return null;
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.')) {
            return null;
        }
        try {
            byte[] payload = B64URL_DEC.decode(token.substring(0, dot));
            byte[] sig = B64URL_DEC.decode(token.substring(dot + 1));
            if (!verifyBytes(keyPair.getPublic(), payload, sig)) {
                return null;
            }
            return MAPPER.readValue(payload, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (IllegalArgumentException | java.io.IOException e) {
            return null;
        }
    }

    /**
     * @param publicKey
     *            verifier key
     * @param payload
     *            signed bytes
     * @param derSignature
     *            DER encoded ECDSA signature
     * @return true if valid; false on any error
     */
    public static boolean verifyBytes(@NotNull PublicKey publicKey, byte[] payload, byte[] derSignature) {
        try {
            Signature s = Signature.getInstance(ALG);
            s.initVerify(publicKey);
            s.update(payload);
            return s.verify(derSignature);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /**
     * @param spkiBase64
     *            base64 SPKI DER
     * @return EC public key
     * @throws GeneralSecurityException
     *             if not a valid EC key
     */
    @NotNull
    public static PublicKey parsePublicKey(@NotNull String spkiBase64) throws GeneralSecurityException {
        try {
            return KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(spkiBase64.trim())));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("bad key encoding", e);
        }
    }

    /** @return 256-bit random url-safe id with prefix */
    @NotNull
    public static String newId(@NotNull String prefix) {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return prefix + B64URL.encodeToString(b);
    }

    /** @return lowercase hex SHA-256 of the UTF-8 string */
    @NotNull
    public static String sha256Hex(@NotNull String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte x : d) {
                sb.append(String.format("%02x", x));
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Constant-time string comparison. */
    public static boolean safeEquals(@Nullable String a, @Nullable String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
