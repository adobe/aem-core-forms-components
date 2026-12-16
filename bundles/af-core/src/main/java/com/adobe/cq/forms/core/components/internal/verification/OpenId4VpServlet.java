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
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.Servlet;
import javax.servlet.http.HttpServletResponse;

import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.servlets.SlingAllMethodsServlet;
import org.jetbrains.annotations.NotNull;
import org.osgi.service.component.annotations.Component;

import com.adobe.cq.forms.core.components.internal.form.FeatureToggleConstants;
import com.adobe.cq.forms.core.components.util.ComponentUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Endpoints of the native OpenID4VP verifier ({@link OpenId4VpFieldVerifier}). The wallet calls them server to server
 * without an AEM session, so the path is excluded from authentication.
 * <ul>
 * <li>GET/POST {@code ?op=request&tx=} - request object for the wallet ({@code request_uri})</li>
 * <li>POST {@code ?op=response&tx=} - wallet {@code direct_post} with {@code vp_token} / {@code error}</li>
 * <li>GET {@code ?op=consent&tx=} - page that sends the person to their wallet, then back to the form</li>
 * <li>GET {@code ?op=state&tx=} - polled by the consent page</li>
 * <li>GET {@code ?op=done&fdv=} - where the wallet sends the browser when the form waits in-page</li>
 * </ul>
 * The referrer filter (and, if enabled for anonymous requests, the CSRF filter) must exclude this path, because wallets
 * post without a Referer or CSRF token.
 */
@Component(
    service = Servlet.class,
    property = { "sling.servlet.paths=" + OpenId4VpFieldVerifier.ENDPOINT_PATH,
        "sling.servlet.methods=GET", "sling.servlet.methods=POST",
        "sling.auth.requirements=-" + OpenId4VpFieldVerifier.ENDPOINT_PATH })
public class OpenId4VpServlet extends SlingAllMethodsServlet {

    private static final long serialVersionUID = 1L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    protected void doGet(@NotNull SlingHttpServletRequest request, @NotNull SlingHttpServletResponse response)
        throws IOException {
        handle(request, response, false);
    }

    @Override
    protected void doPost(@NotNull SlingHttpServletRequest request, @NotNull SlingHttpServletResponse response)
        throws IOException {
        handle(request, response, true);
    }

    private void handle(SlingHttpServletRequest request, SlingHttpServletResponse response, boolean post)
        throws IOException {
        response.setHeader("Cache-Control", "no-store");
        if (!ComponentUtils.isToggleEnabled(FeatureToggleConstants.FT_AGENT_VERIFIED_FIELDS)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String op = String.valueOf(request.getParameter("op"));
        String tx = request.getParameter("tx");
        switch (op) {
            case "request": {
                String jwt = OpenId4VpFieldVerifier.requestObject(tx);
                if (jwt == null) {
                    json(response, 404, error("invalid_request_uri", "Unknown or expired request"));
                    return;
                }
                write(response, 200, "application/oauth-authz-req+jwt", jwt);
                return;
            }
            case "response": {
                if (!post) {
                    response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                    return;
                }
                Map<String, String> params = new LinkedHashMap<>();
                for (String name : new String[] { "state", "vp_token", "error", "error_description" }) {
                    String v = request.getParameter(name);
                    if (v != null) {
                        params.put(name, v);
                    }
                }
                OpenId4VpFieldVerifier.WalletResponse r = OpenId4VpFieldVerifier.handleResponse(tx, params);
                json(response, r.getStatus(), r.getBody());
                return;
            }
            case "consent": {
                String html = OpenId4VpFieldVerifier.consentPage(tx);
                if (html == null) {
                    write(response, 410, "text/html", "<!doctype html><p>This link expired or was already used. "
                        + "Go back to the form and start again.</p>");
                    return;
                }
                // The form shows this page in an in-page dialog, so only the same origin may frame it.
                response.setHeader("X-Frame-Options", "SAMEORIGIN");
                response.setHeader("Content-Security-Policy", "frame-ancestors 'self'");
                write(response, 200, "text/html", html);
                return;
            }
            case "done":
                response.setHeader("X-Frame-Options", "SAMEORIGIN");
                write(response, 200, "text/html", OpenId4VpFieldVerifier.donePage(request.getParameter("fdv")));
                return;
            case "state":
                json(response, 200, OpenId4VpFieldVerifier.browserState(tx));
                return;
            default:
                json(response, 400, error("invalid_request", "Unknown op"));
        }
    }

    private static Map<String, Object> error(String code, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", code);
        m.put("error_description", description);
        return m;
    }

    private static void json(SlingHttpServletResponse response, int status, Object body) throws IOException {
        write(response, status, "application/json", MAPPER.writeValueAsString(body));
    }

    private static void write(SlingHttpServletResponse response, int status, String type, String body)
        throws IOException {
        response.setStatus(status);
        response.setContentType(type);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
    }
}
