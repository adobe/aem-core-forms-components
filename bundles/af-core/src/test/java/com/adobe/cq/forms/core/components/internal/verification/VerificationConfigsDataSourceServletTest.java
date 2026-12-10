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
import java.util.Arrays;
import java.util.List;

import org.apache.sling.api.resource.Resource;
import org.apache.sling.caconfig.resource.ConfigurationResourceResolver;
import org.apache.sling.testing.mock.sling.servlet.MockSlingHttpServletRequest;
import org.apache.sling.testing.mock.sling.servlet.MockSlingHttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import com.adobe.granite.ui.components.Value;
import com.adobe.granite.ui.components.ds.DataSource;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(AemContextExtension.class)
class VerificationConfigsDataSourceServletTest {

    private final AemContext context = FormsCoreComponentTestContext.newAemContext();

    @Test
    void listsConfigurationsVisibleToTheFormOnce() {
        context.create().resource("/content/forms/af/demo/jcr:content", "cq:conf", "/conf/agent");
        context.create().resource("/content/forms/af/demo/jcr:content/guideContainer");
        // Only reachable through the form's cq:conf (AEM Forms points sling:configRef elsewhere).
        context.create().resource("/conf/agent/settings/cloudconfigs/fd-verification/formwallet/jcr:content",
            "jcr:title", "Form wallet");
        Resource own = context.create().resource("/conf/demo/settings/cloudconfigs/fd-verification/wallet");
        context.create().resource(own.getPath() + "/jcr:content", "jcr:title", "Driving licence wallet");
        Resource global = context.create().resource("/conf/global/settings/cloudconfigs/fd-verification/wallet");
        context.create().resource(global.getPath() + "/jcr:content", "jcr:title", "Shadowed by /conf/demo");
        Resource other = context.create().resource("/conf/global/settings/cloudconfigs/fd-verification/acme");
        context.create().resource(other.getPath() + "/jcr:content", "displayName", "Acme Health");

        ConfigurationResourceResolver caResolver = mock(ConfigurationResourceResolver.class);
        when(caResolver.getResourceCollection(any(Resource.class), eq("settings/cloudconfigs"), eq("fd-verification")))
            .thenReturn(Arrays.asList(own, global, other));
        VerificationConfigsDataSourceServlet servlet = new VerificationConfigsDataSourceServlet();
        servlet.setConfigResolver(caResolver);

        MockSlingHttpServletRequest request = context.request();
        // A new, unsaved field: the servlet must fall back to the nearest existing ancestor.
        request.setAttribute(Value.CONTENTPATH_ATTRIBUTE, "/content/forms/af/demo/jcr:content/guideContainer/new");
        servlet.doGet(request, new MockSlingHttpServletResponse());

        List<String> options = new ArrayList<>();
        ((DataSource) request.getAttribute(DataSource.class.getName())).iterator()
            .forEachRemaining(r -> options.add(r.getValueMap().get("value", "") + "|" + r.getValueMap().get("text", "")));
        assertEquals(Arrays.asList("|None", "wallet|Driving licence wallet (wallet)", "acme|Acme Health (acme)",
            "formwallet|Form wallet (formwallet)"), options);
    }
}
