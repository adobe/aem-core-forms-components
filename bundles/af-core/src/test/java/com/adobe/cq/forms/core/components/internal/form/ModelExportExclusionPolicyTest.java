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
package com.adobe.cq.forms.core.components.internal.form;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.sling.api.resource.Resource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ModelExportExclusionPolicyTest {
    private static final String RESOURCE_TYPE = "core/fd/components/form/container/v2/container";

    @Test
    void excludesNestedRecipientsWithoutChangingSourceOrOtherEmailProperties() {
        ModelExportExclusionPolicy policy = policy("/fd:submit/email/mailto");
        Map<String, Object> email = new LinkedHashMap<>();
        email.put("mailto", new String[] { "recipient@example.com" });
        email.put("subject", "Contact request");
        Map<String, Object> properties = Collections.singletonMap("fd:submit", Collections.singletonMap("email", email));

        Map<String, Object> filtered = policy.filter(resource(true), properties);
        Map<?, ?> exportedEmail = (Map<?, ?>) ((Map<?, ?>) filtered.get("fd:submit")).get("email");

        assertFalse(exportedEmail.containsKey("mailto"));
        assertEquals("Contact request", exportedEmail.get("subject"));
        assertTrue(email.containsKey("mailto"));
    }

    @Test
    void removesOnlyExactPointersAndSupportsEscapedMapKeys() {
        ModelExportExclusionPolicy policy = policy("/private", "/custom/a~1b/~0private", "/missing/child");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("private", "hidden");
        properties.put("custom", Collections.singletonMap("a/b", Collections.singletonMap("~private", "hidden")));
        properties.put("other", Collections.singletonMap("private", "visible"));

        Map<String, Object> filtered = policy.filter(resource(true), properties);

        assertFalse(filtered.containsKey("private"));
        assertTrue(((Map<?, ?>) ((Map<?, ?>) filtered.get("custom")).get("a/b")).isEmpty());
        assertEquals(properties.get("other"), filtered.get("other"));
        assertTrue(properties.containsKey("private"));
    }

    @Test
    void leavesNonmatchingTypesAndNonMapBranchesUntouched() {
        ModelExportExclusionPolicy policy = policy("/private/child", "/values/0");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("private", "visible");
        properties.put("values", Arrays.asList("first", "second"));

        assertSame(properties, policy.filter(resource(false), properties));
        assertEquals(properties, policy.filter(resource(true), properties));
    }

    @Test
    void rejectsMalformedPolicies() {
        for (String path : Arrays.asList(null, "", "private", "/private/*", "/private/~2", "/private/~")) {
            assertThrows(IllegalArgumentException.class, () -> policy(path));
        }
        ModelExportExclusionPolicy policy = new ModelExportExclusionPolicy();
        assertThrows(IllegalArgumentException.class, () -> policy.activate(configuration(new String[0], new String[] { "/private" })));
        assertThrows(IllegalArgumentException.class, () -> policy.activate(configuration(new String[] { " " }, new String[] {
            "/private" })));
        assertThrows(IllegalArgumentException.class, () -> policy.activate(configuration(new String[] { RESOURCE_TYPE },
            new String[0])));
    }

    @Test
    void retainsPreviousPolicyOnInvalidUpdateAndAcceptsValidUpdates() {
        ModelExportExclusionPolicy policy = policy("/first");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("first", "one");
        properties.put("second", "two");

        policy.modified(configuration(new String[] { RESOURCE_TYPE }, new String[] { "invalid" }));
        assertEquals(Collections.singletonMap("second", "two"), policy.filter(resource(true), properties));

        policy.modified(configuration(new String[] { RESOURCE_TYPE }, new String[] { "/second" }));
        assertEquals(Collections.singletonMap("first", "one"), policy.filter(resource(true), properties));
    }

    private ModelExportExclusionPolicy policy(String... paths) {
        ModelExportExclusionPolicy policy = new ModelExportExclusionPolicy();
        policy.activate(configuration(new String[] { RESOURCE_TYPE }, paths));
        return policy;
    }

    private ModelExportExclusionPolicy.Configuration configuration(String[] types, String[] paths) {
        ModelExportExclusionPolicy.Configuration configuration = mock(ModelExportExclusionPolicy.Configuration.class);
        when(configuration.resourceTypes()).thenReturn(types);
        when(configuration.excludedProperties()).thenReturn(paths);
        return configuration;
    }

    private Resource resource(boolean matches) {
        Resource resource = mock(Resource.class);
        when(resource.isResourceType(RESOURCE_TYPE)).thenReturn(matches);
        return resource;
    }
}
