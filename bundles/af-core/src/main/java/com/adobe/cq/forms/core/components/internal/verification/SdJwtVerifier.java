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
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Verifies an SD-JWT VC presentation with key binding ({@code issuer-jwt~disclosure~...~kb-jwt}), ES256 only.
 * <ul>
 * <li>issuer JWT: {@code typ=dc+sd-jwt}, signed by a pinned issuer key ({@code kid}), not expired, {@code _sd_alg=sha-256}</li>
 * <li>every disclosure digest is covered by an {@code _sd} array of the signed payload, no duplicates</li>
 * <li>KB-JWT: {@code typ=kb+jwt}, signed by {@code cnf.jwk}, {@code aud} and {@code nonce} match the request,
 * fresh {@code iat}, {@code sd_hash} over the presented issuer JWT and disclosures</li>
 * </ul>
 * Uses JDK crypto only.
 */
public final class SdJwtVerifier {

    static final long MAX_KB_AGE_S = 300;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Decoder B64URL_DEC = Base64.getUrlDecoder();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    private SdJwtVerifier() {}

    /** Verified presentation: issuer, vct and the reconstructed (disclosed + always-visible) claims. */
    public static final class Result {
        private final String issuer;
        private final String vct;
        private final ObjectNode claims;
        private final String holderKeyThumbprint;

        Result(String issuer, String vct, ObjectNode claims, String holderKeyThumbprint) {
            this.issuer = issuer;
            this.vct = vct;
            this.claims = claims;
            this.holderKeyThumbprint = holderKeyThumbprint;
        }

        public String getIssuer() {
            return issuer;
        }

        public String getVct() {
            return vct;
        }

        public ObjectNode getClaims() {
            return claims.deepCopy();
        }

        /** RFC 7638 thumbprint of the holder's device key; stable per credential, used as subject reference. */
        public String getHolderKeyThumbprint() {
            return holderKeyThumbprint;
        }

        /**
         * @param path
         *            claim path, e.g. {@code ["address", "postal_code"]}
         * @return the value or null
         */
        @Nullable
        public JsonNode claim(@NotNull List<String> path) {
            JsonNode cur = claims;
            for (String p : path) {
                cur = cur == null ? null : cur.get(p);
            }
            return cur;
        }
    }

    /**
     * @param presentation
     *            SD-JWT with key binding
     * @param issuerKeys
     *            trusted issuer keys (JWK objects with {@code kid})
     * @param aud
     *            expected KB-JWT audience (the request's client_id)
     * @param nonce
     *            expected KB-JWT nonce
     * @param nowSeconds
     *            current time
     * @return verified result
     * @throws GeneralSecurityException
     *             on any failed check; the message says which
     */
    @NotNull
    public static Result verify(@NotNull String presentation, @NotNull List<JsonNode> issuerKeys, @NotNull String aud,
        @NotNull String nonce, long nowSeconds) throws GeneralSecurityException {
        String[] parts = presentation.split("~", -1);
        if (parts.length < 3) {
            throw new GeneralSecurityException("Not an SD-JWT with key binding");
        }
        String issuerJwt = parts[0];
        String kbJwt = parts[parts.length - 1];
        List<String> disclosures = new ArrayList<>(Arrays.asList(parts).subList(1, parts.length - 1));

        JsonNode header = decodePart(issuerJwt, 0);
        if (!"dc+sd-jwt".equals(header.path("typ").asText())) {
            throw new GeneralSecurityException("Unexpected credential typ " + header.path("typ").asText());
        }
        JsonNode issuerKey = null;
        for (JsonNode k : issuerKeys) {
            if (k.path("kid").asText("").equals(header.path("kid").asText(null))) {
                issuerKey = k;
            }
        }
        if (issuerKey == null) {
            throw new GeneralSecurityException("Untrusted issuer key");
        }
        JsonNode payload = verifyJws(issuerJwt, toPublicKey(issuerKey));
        if (payload.has("exp") && payload.path("exp").asLong() < nowSeconds) {
            throw new GeneralSecurityException("Credential expired");
        }
        if (!"sha-256".equals(payload.path("_sd_alg").asText())) {
            throw new GeneralSecurityException("Unsupported _sd_alg");
        }

        Set<String> digests = new HashSet<>();
        collectDigests(payload, digests);
        Map<String, JsonNode> disclosed = new HashMap<>();
        for (String encoded : disclosures) {
            String digest = sha256B64u(encoded);
            if (!digests.contains(digest)) {
                throw new GeneralSecurityException("Disclosure not covered by issuer signature");
            }
            if (disclosed.containsKey(digest)) {
                throw new GeneralSecurityException("Duplicate disclosure");
            }
            JsonNode d = readJson(B64URL_DEC.decode(encoded));
            if (!d.isArray() || d.size() != 3 || !d.get(1).isTextual()) {
                throw new GeneralSecurityException("Unsupported disclosure");
            }
            disclosed.put(digest, d);
        }

        JsonNode cnf = payload.path("cnf").path("jwk");
        if (!cnf.isObject()) {
            throw new GeneralSecurityException("Credential has no holder key");
        }
        JsonNode kbHeader = decodePart(kbJwt, 0);
        JsonNode kb = verifyJws(kbJwt, toPublicKey(cnf));
        if (!"kb+jwt".equals(kbHeader.path("typ").asText())) {
            throw new GeneralSecurityException("Missing key-binding JWT");
        }
        if (!aud.equals(kb.path("aud").asText(null))) {
            throw new GeneralSecurityException("Key binding aud mismatch");
        }
        if (!nonce.equals(kb.path("nonce").asText(null))) {
            throw new GeneralSecurityException("Key binding nonce mismatch");
        }
        if (Math.abs(nowSeconds - kb.path("iat").asLong(0)) > MAX_KB_AGE_S) {
            throw new GeneralSecurityException("Key binding too old");
        }
        StringBuilder sdPart = new StringBuilder(issuerJwt).append('~');
        for (String d : disclosures) {
            sdPart.append(d).append('~');
        }
        if (!sha256B64u(sdPart.toString()).equals(kb.path("sd_hash").asText(null))) {
            throw new GeneralSecurityException("sd_hash mismatch");
        }
        return new Result(payload.path("iss").asText(null), payload.path("vct").asText(null),
            reconstruct(payload, disclosed), thumbprint(cnf));
    }

    private static void collectDigests(JsonNode obj, Set<String> out) {
        if (obj == null || !obj.isObject()) {
            return;
        }
        for (JsonNode d : obj.path("_sd")) {
            out.add(d.asText());
        }
        Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (!"_sd".equals(e.getKey()) && e.getValue().isObject()) {
                collectDigests(e.getValue(), out);
            }
        }
    }

    private static ObjectNode reconstruct(JsonNode obj, Map<String, JsonNode> disclosed) {
        ObjectNode out = MAPPER.createObjectNode();
        Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String k = e.getKey();
            if ("_sd".equals(k) || "_sd_alg".equals(k) || "cnf".equals(k)) {
                continue;
            }
            if (e.getValue().isObject()) {
                ObjectNode nested = reconstruct(e.getValue(), disclosed);
                if (nested.size() > 0) {
                    out.set(k, nested);
                }
            } else {
                out.set(k, e.getValue());
            }
        }
        for (JsonNode d : obj.path("_sd")) {
            JsonNode disclosure = disclosed.get(d.asText());
            if (disclosure != null) {
                out.set(disclosure.get(1).asText(), disclosure.get(2));
            }
        }
        return out;
    }

    /** Verifies an ES256 compact JWS and returns its payload. */
    static JsonNode verifyJws(String jws, PublicKey key) throws GeneralSecurityException {
        String[] p = jws.split("\\.", -1);
        if (p.length != 3) {
            throw new GeneralSecurityException("Malformed JWT");
        }
        if (!"ES256".equals(decodePart(jws, 0).path("alg").asText())) {
            throw new GeneralSecurityException("Only ES256 is accepted");
        }
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initVerify(key);
        sig.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        byte[] raw;
        try {
            raw = B64URL_DEC.decode(p[2]);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Malformed signature");
        }
        if (raw.length != 64 || !sig.verify(rawToDer(raw))) {
            throw new GeneralSecurityException("Invalid signature");
        }
        return decodePart(jws, 1);
    }

    static JsonNode decodePart(String jwt, int index) throws GeneralSecurityException {
        String[] p = jwt.split("\\.", -1);
        if (p.length != 3) {
            throw new GeneralSecurityException("Malformed JWT");
        }
        try {
            return readJson(B64URL_DEC.decode(p[index]));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Malformed JWT");
        }
    }

    private static JsonNode readJson(byte[] bytes) throws GeneralSecurityException {
        try {
            return MAPPER.readTree(bytes);
        } catch (IOException e) {
            throw new GeneralSecurityException("Malformed JSON");
        }
    }

    /**
     * @param jwk
     *            EC P-256 public JWK
     * @return public key
     * @throws GeneralSecurityException
     *             if not a P-256 key
     */
    @NotNull
    public static PublicKey toPublicKey(@NotNull JsonNode jwk) throws GeneralSecurityException {
        if (!"EC".equals(jwk.path("kty").asText()) || !"P-256".equals(jwk.path("crv").asText())) {
            throw new GeneralSecurityException("Only EC P-256 keys are supported");
        }
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
        ECPoint point = new ECPoint(new BigInteger(1, B64URL_DEC.decode(jwk.path("x").asText())),
            new BigInteger(1, B64URL_DEC.decode(jwk.path("y").asText())));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, spec));
    }

    private static String thumbprint(JsonNode jwk) {
        return sha256B64u("{\"crv\":\"" + jwk.path("crv").asText() + "\",\"kty\":\"EC\",\"x\":\""
            + jwk.path("x").asText() + "\",\"y\":\"" + jwk.path("y").asText() + "\"}");
    }

    static String sha256B64u(String s) {
        try {
            return B64URL.encodeToString(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** JOSE R||S (64 bytes) to ASN.1 DER as expected by the JDK. */
    static byte[] rawToDer(byte[] raw) {
        byte[] r = derInt(Arrays.copyOfRange(raw, 0, 32));
        byte[] s = derInt(Arrays.copyOfRange(raw, 32, 64));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x30);
        out.write(r.length + s.length);
        out.write(r, 0, r.length);
        out.write(s, 0, s.length);
        return out.toByteArray();
    }

    private static byte[] derInt(byte[] v) {
        int i = 0;
        while (i < v.length - 1 && v[i] == 0 && (v[i + 1] & 0x80) == 0) {
            i++;
        }
        boolean pad = (v[i] & 0x80) != 0;
        int len = v.length - i + (pad ? 1 : 0);
        byte[] out = new byte[len + 2];
        out[0] = 0x02;
        out[1] = (byte) len;
        System.arraycopy(v, i, out, 2 + (pad ? 1 : 0), v.length - i);
        return out;
    }
}
