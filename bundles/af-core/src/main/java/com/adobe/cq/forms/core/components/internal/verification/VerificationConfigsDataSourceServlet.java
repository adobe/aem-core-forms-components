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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.servlet.Servlet;

import org.apache.commons.lang3.StringUtils;
import org.apache.jackrabbit.JcrConstants;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ResourceUtil;
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.api.servlets.SlingSafeMethodsServlet;
import org.apache.sling.api.wrappers.ValueMapDecorator;
import org.apache.sling.caconfig.resource.ConfigurationResourceResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicyOption;

import com.adobe.granite.ui.components.Value;
import com.adobe.granite.ui.components.ds.DataSource;
import com.adobe.granite.ui.components.ds.SimpleDataSource;
import com.adobe.granite.ui.components.ds.ValueMapResource;

/**
 * Options for the form container's "Verification configuration" select: every {@code fd-verification} cloud
 * configuration visible to the form (its own configuration, its parents and {@code /conf/global}).
 */
@Component(
    service = Servlet.class,
    property = {
        "sling.servlet.resourceTypes=" + VerificationConfigsDataSourceServlet.RESOURCE_TYPE,
        "sling.servlet.methods=GET",
        "sling.servlet.extensions=html"
    })
public class VerificationConfigsDataSourceServlet extends SlingSafeMethodsServlet {

    public static final String RESOURCE_TYPE = "core/fd/components/form/container/v2/datasource/verificationconfigs";

    private static final long serialVersionUID = 1L;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policyOption = ReferencePolicyOption.GREEDY)
    private transient volatile ConfigurationResourceResolver configResolver;

    void setConfigResolver(ConfigurationResourceResolver configResolver) {
        this.configResolver = configResolver;
    }

    @Override
    protected void doGet(@NotNull SlingHttpServletRequest request, @NotNull SlingHttpServletResponse response) {
        ResourceResolver resolver = request.getResourceResolver();
        List<Resource> options = new ArrayList<>();
        options.add(option(resolver, "None", ""));
        Resource context = contextResource(resolver, contentPath(request));
        ConfigurationResourceResolver caResolver = configResolver;
        Set<String> seen = new LinkedHashSet<>();
        if (context != null && caResolver != null) {
            List<Resource> configs = new ArrayList<>(caResolver.getResourceCollection(context,
                VerificationConstants.CLOUDCONFIG_BUCKET, StringUtils.removeEnd(VerificationConstants.CLOUDCONFIG_PREFIX, "/")));
            String conf = VerifierRegistry.formConfContainer(context);
            Resource bucket = conf == null ? null
                : resolver.getResource(conf + "/" + VerificationConstants.CLOUDCONFIG_BUCKET + "/"
                    + StringUtils.removeEnd(VerificationConstants.CLOUDCONFIG_PREFIX, "/"));
            if (bucket != null) {
                bucket.getChildren().forEach(configs::add);
            }
            for (Resource config : configs) {
                Resource content = config.getChild(JcrConstants.JCR_CONTENT);
                if (content == null || !seen.add(config.getName())) {
                    continue;
                }
                ValueMap vm = content.getValueMap();
                String title = vm.get("jcr:title", vm.get("displayName", config.getName()));
                options.add(option(resolver, title + " (" + config.getName() + ")", config.getName()));
            }
        }
        request.setAttribute(DataSource.class.getName(), new SimpleDataSource(options.iterator()));
    }

    @Nullable
    private static String contentPath(SlingHttpServletRequest request) {
        Object attr = request.getAttribute(Value.CONTENTPATH_ATTRIBUTE);
        return attr instanceof String ? (String) attr : request.getRequestPathInfo().getSuffix();
    }

    /** The dialog may be opened for a component that is not saved yet, so fall back to the nearest existing parent. */
    @Nullable
    static Resource contextResource(ResourceResolver resolver, @Nullable String path) {
        String p = path;
        while (StringUtils.isNotBlank(p) && !"/".equals(p)) {
            Resource r = resolver.getResource(p);
            if (r != null) {
                return r;
            }
            p = ResourceUtil.getParent(p);
        }
        return null;
    }

    private static Resource option(ResourceResolver resolver, String text, String value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", text);
        m.put("value", value);
        return new ValueMapResource(resolver, "", JcrConstants.NT_UNSTRUCTURED, new ValueMapDecorator(m));
    }
}
