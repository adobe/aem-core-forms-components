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
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.Part;

import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.adobe.cq.forms.core.components.internal.form.FeatureToggleConstants;
import com.adobe.cq.forms.core.components.util.ComponentUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Server-side submission guard. The product submit servlet ({@code /adobe/forms/af/submit/*}) is an OSGi HTTP
 * Whiteboard servlet in the {@code com.adobe.aem.adobeapi} context, outside Sling, so this is a whiteboard filter in
 * that same context (a Sling filter would never run).
 * <p>
 * Server-side submission guard: hints in the UI are not security. Every submit of a form that has verification rules is
 * re-checked here, whatever the client did. Rejected submits get HTTP 409 with {decision, reasons}; accepted ones
 * consume their evidence (no replay) and store the signed manifest.
 */
@Component(
    service = Filter.class,
    property = {
        "osgi.http.whiteboard.filter.pattern=/forms/af/submit/*",
        "osgi.http.whiteboard.context.select=(osgi.http.whiteboard.context.name=com.adobe.aem.adobeapi)",
        "service.ranking:Integer=1000" })
public class SubmitGateFilter implements Filter {

    private static final Logger LOG = LoggerFactory.getLogger(SubmitGateFilter.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Set by Sling authentication on requests it authenticated (AuthenticationSupport.REQUEST_ATTRIBUTE_RESOLVER). */
    private static final long MAX_PART_BYTES = 5L * 1024 * 1024;
    static final String RESOLVER_ATTRIBUTE = "org.apache.sling.auth.core.ResourceResolver";

    @Reference
    private VerificationService service;

    void setService(VerificationService service) {
        this.service = service;
    }

    @Override
    public void init(FilterConfig filterConfig) {
        // nothing to do
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
        throws IOException, ServletException {
        if (!(req instanceof HttpServletRequest)
            || !ComponentUtils.isToggleEnabled(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS)
            || !"POST".equalsIgnoreCase(((HttpServletRequest) req).getMethod())) {
            chain.doFilter(req, res);
            return;
        }
        HttpServletRequest request = (HttpServletRequest) req;
        Object resolver = request.getAttribute(RESOLVER_ATTRIBUTE);
        if (!(resolver instanceof ResourceResolver)) {
            LOG.warn("Submission guard: no resource resolver on submit request, cannot check verification rules");
            chain.doFilter(req, res);
            return;
        }
        Resource container = resolveContainer((ResourceResolver) resolver, request.getRequestURI());
        if (container == null || FieldVerificationRule.collect(container).isEmpty()) {
            chain.doFilter(req, res);
            return;
        }
        JsonNode data = parse(param(request, "data"));
        JsonNode meta = parse(param(request, "submitMetadata"));
        JsonNode fdv = meta == null ? null : meta.get(VerificationConstants.SUBMIT_METADATA_KEY);
        List<String> tokens = new ArrayList<>(
            fdv == null ? Collections.emptyList() : VerificationServlet.tokens(fdv.get("evidence")));
        // Redirect sign-in: the evidence stays on the server, found through the browser's HttpOnly cookie.
        service.verifiedFields(request).values().forEach(f -> {
            Object t = f.get("evidence");
            if (t instanceof String && !tokens.contains(t)) {
                tokens.add((String) t);
            }
        });
        String[] cookie = VerificationService.bindingCookie(request);
        String ref = fdv == null ? null : VerificationServlet.textOrNull(fdv.get("submissionRef"));
        if (ref == null && cookie != null) {
            ref = cookie[0];
        }
        Map<String, Object> result = service.decide(container, data, tokens,
            fdv == null ? null : VerificationServlet.origins(fdv.get("declaredOrigins")), fdv, true, ref);
        if (Boolean.TRUE.equals(result.get("accepted"))) {
            if (cookie != null && cookie[0].equals(result.get("submissionRef"))) {
                service.allowDor(cookie[0], cookie[1]);
            }
            LOG.info("Submission guard accepted submit for {} with decision {}", container.getPath(),
                result.get("decision"));
            request.setAttribute("fd.verification.decision", result.get("decision"));
            chain.doFilter(req, res);
            return;
        }
        LOG.info("Submission guard rejected submit for {} with decision {}", container.getPath(),
            result.get("decision"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("decision", result.get("decision"));
        body.put("reasons", result.get("reasons"));
        body.put("message", "Submission refused by the form's verification policy.");
        addInlineErrors(body, container, result.get("reasons"));
        HttpServletResponse response = (HttpServletResponse) res;
        response.setStatus(409);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        MAPPER.writeValue(response.getWriter(), body);
    }

    /**
     * Adds the runtime's server-side validation format so the form's default submit error handler shows the reasons
     * and how to fix them (the form's verifier link) to the person or agent filling the form.
     */
    private void addInlineErrors(Map<String, Object> body, Resource container, Object reasons) {
        if (!(reasons instanceof List)) {
            return;
        }
        List<Map<String, Object>> verifiers = service.describeVerifiers(container);
        String verifier = verifiers.isEmpty() || verifiers.get(0).get("name") == null ? "the verifier"
            : String.valueOf(verifiers.get(0).get("name"));
        List<Map<String, Object>> errors = new ArrayList<>();
        boolean verifierIssue = false;
        for (Object o : (List<?>) reasons) {
            if (o instanceof Map && ((Map<?, ?>) o).get("message") != null) {
                errors.add(Collections.singletonMap("message", ((Map<?, ?>) o).get("message")));
                Object code = ((Map<?, ?>) o).get("code");
                verifierIssue |= !VerificationConstants.CODE_SOURCE_CONFLICT.equals(code)
                    && !VerificationConstants.CODE_LOW_CONFIDENCE.equals(code);
            }
        }
        if (verifierIssue) {
            errors.add(Collections.singletonMap("message", "Typed values are not accepted for these fields. Use \"Fill with "
                + verifier + "\" at the top of the form, sign in there and approve; the form returns with them filled."));
        }
        body.put("errorType", "SSV_VALIDATION_ERROR");
        body.put("errors", errors);
    }

    @Nullable
    static Resource resolveContainer(ResourceResolver resolver, @Nullable String requestUri) {
        String id = StringUtils.substringAfter(requestUri, VerificationConstants.SUBMIT_PATH_PREFIX);
        // the id is standard Base64 and may itself contain '/', so take the whole remainder
        if (StringUtils.isBlank(id) || id.length() > 2048) {
            return null;
        }
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(id), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!decoded.startsWith("/")) {
            return null;
        }
        Resource r = resolver.getResource(decoded);
        if (r == null) {
            return null;
        }
        if (ComponentUtils.isAFContainer(r)) {
            return r;
        }
        Resource content = r.getChild("jcr:content");
        return content == null ? null : findContainer(content, 0);
    }

    private static Resource findContainer(Resource parent, int depth) {
        if (ComponentUtils.isAFContainer(parent)) {
            return parent;
        }
        if (depth > 3) {
            return null;
        }
        for (Resource child : parent.getChildren()) {
            Resource found = findContainer(child, depth + 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Nullable
    private static String param(HttpServletRequest request, String name) {
        String value = request.getParameter(name);
        if (value != null) {
            return value;
        }
        String type = StringUtils.defaultString(request.getContentType());
        if (!type.startsWith("multipart/")) {
            return null;
        }
        try {
            Part part = request.getPart(name);
            if (part == null || part.getSize() > MAX_PART_BYTES) {
                return null;
            }
            return org.apache.commons.io.IOUtils.toString(part.getInputStream(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException | ServletException | IllegalStateException e) {
            LOG.debug("Submission guard: could not read part {}", name, e);
            return null;
        }
    }

    @Nullable
    private static JsonNode parse(@Nullable String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void destroy() {
        // nothing to do
    }
}
