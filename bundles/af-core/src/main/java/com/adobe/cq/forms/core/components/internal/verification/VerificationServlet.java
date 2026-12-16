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

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.Servlet;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.servlets.SlingAllMethodsServlet;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.adobe.cq.forms.core.components.internal.form.FeatureToggleConstants;
import com.adobe.cq.forms.core.components.internal.form.FormConstants;
import com.adobe.cq.forms.core.components.util.ComponentUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Page-runtime API for agent-verified fields, addressed on the form container: {@code <container>.fdverify.json?op=...}
 * <ul>
 * <li>POST op=start {fields, proposedValues, returnUrl}</li>
 * <li>GET op=authorize&amp;return=/path - redirect flow: binds a cookie and redirects to the verifier</li>
 * <li>GET op=status (cookie) or op=status&amp;challenge=... (header X-FD-Verify-Binding)</li>
 * <li>POST op=decide {data, evidence, declaredOrigins} - pre-submit guard preview</li>
 * <li>GET op=dor (.pdf or .json) - Submission Evidence Manifest for the browser holding the binding cookie</li>
 * <li>GET op=verifiers - registry + authoring check for this form</li>
 * </ul>
 */
@Component(
    service = Servlet.class,
    property = { "sling.servlet.resourceTypes=" + FormConstants.RT_FD_FORM_CONTAINER_V2,
        "sling.servlet.selectors=" + VerificationConstants.SELECTOR_VERIFY, "sling.servlet.extensions=json",
        "sling.servlet.extensions=pdf", "sling.servlet.methods=GET", "sling.servlet.methods=POST" })
public class VerificationServlet extends SlingAllMethodsServlet {

    private static final long serialVersionUID = 1L;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_BODY = 512 * 1024;
    static final String BINDING_HEADER = "X-FD-Verify-Binding";
    /** Same-origin return path: no scheme, host, backslash or control characters. */
    private static final java.util.regex.Pattern SAFE_RETURN = java.util.regex.Pattern.compile("/[\\w\\-./?=&%:+~,;]*");

    @Reference
    private transient VerificationService service;

    void setService(VerificationService service) {
        this.service = service;
    }

    @Override
    protected void doGet(@NotNull SlingHttpServletRequest request, @NotNull SlingHttpServletResponse response)
        throws IOException {
        if (!ComponentUtils.isToggleEnabled(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String op = StringUtils.defaultString(request.getParameter("op"));
        try {
            switch (op) {
                case "status":
                    write(response, 200, statusFor(request));
                    break;
                case "authorize":
                    authorize(request, response);
                    break;
                case "dor": {
                    String[] cookie = VerificationService.bindingCookie(request);
                    Map<String, Object> m = cookie == null ? null : service.getDor(cookie[0], cookie[1]);
                    if (m == null) {
                        throw new VerificationService.VerificationException(404, "NO_DOR",
                            "No Submission Evidence Manifest for this browser. It is available for 30 minutes after submit.");
                    }
                    if ("pdf".equals(request.getRequestPathInfo().getExtension())) {
                        byte[] pdf = DorPdf.render(m, title(request.getResource()));
                        response.setContentType("application/pdf");
                        response.setHeader("Cache-Control", "no-store");
                        response.setHeader("Content-Disposition",
                            "inline; filename=\"submission-evidence-manifest-" + cookie[0] + ".pdf\"");
                        response.setContentLength(pdf.length);
                        response.getOutputStream().write(pdf);
                    } else {
                        write(response, 200, m);
                    }
                    break;
                }
                case "verifiers":
                    write(response, 200, describe(request.getResource()));
                    break;
                case "keys": {
                    Map<String, Object> k = new LinkedHashMap<>();
                    k.put("alg", "ES256");
                    k.put("format", "spki-der-base64");
                    k.put("key", service.getSigner().getPublicKeySpki());
                    write(response, 200, k);
                    break;
                }
                default:
                    throw new VerificationService.VerificationException(400, "UNKNOWN_OP", "Unknown operation.");
            }
        } catch (VerificationService.VerificationException e) {
            error(response, e);
        }
    }

    @Override
    protected void doPost(@NotNull SlingHttpServletRequest request, @NotNull SlingHttpServletResponse response)
        throws IOException {
        if (!ComponentUtils.isToggleEnabled(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String op = StringUtils.defaultString(request.getParameter("op"));
        try {
            JsonNode body = readBody(request);
            Resource container = request.getResource();
            switch (op) {
                case "start": {
                    List<String> fields = new ArrayList<>();
                    body.path("fields").forEach(n -> fields.add(n.asText()));
                    Map<String, Object> proposed = body.has("proposedValues") ? MAPPER
                        .convertValue(body.get("proposedValues"), new TypeReference<LinkedHashMap<String, Object>>() {})
                        : Collections.emptyMap();
                    String title = title(container);
                    Map<String, Object> out = service.start(container, title, fields, proposed,
                        textOrNull(body.get("returnUrl")));
                    // The cookie lets the submit guard and the receipt find this verification later.
                    setBindingCookie(request, response, out);
                    write(response, 201, out);
                    break;
                }
                case "decide":
                    write(response, 200, service.decide(container, body.get("data"), tokens(body.get("evidence")),
                        origins(body.get("declaredOrigins")), body, false, textOrNull(body.get("submissionRef"))));
                    break;
                default:
                    throw new VerificationService.VerificationException(400, "UNKNOWN_OP", "Unknown operation.");
            }
        } catch (VerificationService.VerificationException e) {
            error(response, e);
        }
    }

    /** Challenge from explicit parameters (script clients) or from the HttpOnly binding cookie (redirect flow). */
    private Map<String, Object> statusFor(SlingHttpServletRequest request)
        throws VerificationService.VerificationException {
        String challenge = request.getParameter("challenge");
        String binding = request.getHeader(BINDING_HEADER);
        if (challenge == null) {
            Cookie c = request.getCookie(VerificationConstants.BINDING_COOKIE);
            String v = c == null ? "" : c.getValue();
            challenge = StringUtils.substringBefore(v, ".");
            binding = StringUtils.substringAfter(v, ".");
        }
        return service.status(challenge, binding);
    }

    /**
     * Redirect-based start: creates the challenge, binds it to this browser with an HttpOnly cookie and sends the
     * browser to the verifier's sign-in and consent page. The verifier sends the browser back to {@code return}.
     */
    private void authorize(SlingHttpServletRequest request, SlingHttpServletResponse response)
        throws IOException, VerificationService.VerificationException {
        Resource container = request.getResource();
        String ret = request.getParameter("return");
        if (ret == null || ret.startsWith("//") || ret.length() > 2000 || !SAFE_RETURN.matcher(ret).matches()) {
            ret = StringUtils.substringBefore(container.getPath(), "/jcr:content") + ".html";
        }
        // Behind a TLS proxy (dispatcher, CDN, tunnel) the browser origin is https on the default port.
        // A spoofed header only changes the return URL, which the verifier checks against its allowlist.
        boolean forwardedHttps = "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        String scheme = forwardedHttps ? "https" : request.getScheme();
        int port = request.getServerPort();
        boolean defaultPort = forwardedHttps || port <= 0 || ("https".equals(scheme) ? port == 443 : port == 80);
        String origin = scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
        Map<String, Object> out = service.start(container, title(container), Collections.emptyList(),
            Collections.emptyMap(), origin + ret);
        setBindingCookie(request, response, out);
        response.setHeader("Cache-Control", "no-store");
        response.sendRedirect(String.valueOf(out.get("consentUrl")));
    }

    private static void setBindingCookie(SlingHttpServletRequest request, SlingHttpServletResponse response,
        Map<String, Object> started) {
        response.addHeader("Set-Cookie",
            VerificationConstants.BINDING_COOKIE + "=" + started.get("challengeId") + "." + started.get("binding")
                + "; Path=/; Max-Age="
                + (VerificationConstants.CHALLENGE_TTL_MS + VerificationConstants.EVIDENCE_TTL_MS) / 1000
                + "; HttpOnly; SameSite=Lax" + (request.isSecure() ? "; Secure" : ""));
    }

    private Map<String, Object> describe(Resource container) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("verifiers", service.describeVerifiers(container));
        List<Map<String, Object>> fields = new ArrayList<>();
        for (FieldVerificationRule r : FieldVerificationRule.collect(container)) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("field", r.getFieldName());
            f.put("verifier", r.getVerifierId());
            f.put("claim", r.getClaim());
            String problem = service.problemWith(container, r);
            f.put("ok", problem == null);
            if (problem != null) {
                f.put("problem", problem);
            }
            fields.add(f);
        }
        out.put("fields", fields);
        return out;
    }

    static String title(Resource container) {
        String t = container.getValueMap().get("jcr:title", String.class);
        Resource parent = container.getParent();
        if (t == null && parent != null) {
            t = parent.getValueMap().get("jcr:title", String.class);
        }
        return t == null ? "Adaptive Form" : t;
    }

    static JsonNode readBody(SlingHttpServletRequest request)
        throws IOException, VerificationService.VerificationException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = request.getReader()) {
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
                if (sb.length() > MAX_BODY) {
                    throw new VerificationService.VerificationException(413, "TOO_LARGE", "Request too large.");
                }
            }
        }
        if (sb.length() == 0) {
            return MAPPER.createObjectNode();
        }
        try {
            JsonNode node = MAPPER.readTree(sb.toString());
            if (node == null || !node.isObject()) {
                throw new VerificationService.VerificationException(400, "INVALID_REQUEST", "Expected a JSON object.");
            }
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new VerificationService.VerificationException(400, "INVALID_REQUEST", "Malformed JSON.");
        }
    }

    @NotNull
    static List<String> tokens(@Nullable JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (n.isTextual() && out.size() < 100) {
                    out.add(n.asText());
                }
            }
        }
        return out;
    }

    @Nullable
    static Map<String, Object> origins(@Nullable JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return MAPPER.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    @Nullable
    static String textOrNull(@Nullable JsonNode n) {
        return n != null && n.isTextual() ? n.asText() : null;
    }

    static void write(SlingHttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        MAPPER.writeValue(response.getWriter(), body);
    }

    static void error(SlingHttpServletResponse response, VerificationService.VerificationException e)
        throws IOException {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", e.getCode());
        err.put("message", e.getMessage());
        write(response, e.getStatus(), Collections.singletonMap("error", err));
    }
}
