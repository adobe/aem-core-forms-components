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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.sling.api.resource.Resource;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonPointer;

@Component(service = ModelExportExclusionPolicy.class, configurationPolicy = ConfigurationPolicy.REQUIRE)
@Designate(ocd = ModelExportExclusionPolicy.Configuration.class, factory = true)
public class ModelExportExclusionPolicy {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModelExportExclusionPolicy.class);
    private static final Pattern INVALID_ESCAPE = Pattern.compile("~(?![01])");
    private static final String WILDCARD = "*";

    @ObjectClassDefinition(
        name = "Adaptive Forms Core Components - Model Export Exclusions",
        description = "Excludes configured properties from JSON exports without changing stored or server-side configuration.")
    public @interface Configuration {
        @AttributeDefinition(
            name = "Resource types",
            description = "Component resource types to match, including their proxy descendants.")
        String[] resourceTypes();

        @AttributeDefinition(
            name = "Excluded properties",
            description = "JSON Pointer paths relative to properties. '*' matches one map-key segment, for example /fd:submit/*/mailto.")
        String[] excludedProperties();
    }

    private volatile Rules rules;

    @Activate
    protected void activate(Configuration configuration) {
        rules = new Rules(configuration);
    }

    @Modified
    protected void modified(Configuration configuration) {
        try {
            rules = new Rules(configuration);
        } catch (IllegalArgumentException e) {
            LOGGER.error("Invalid model export exclusion configuration; retaining the previous policy", e);
        }
    }

    public Map<String, Object> filter(Resource resource, Map<String, Object> properties) {
        Rules current = rules;
        if (current.resourceTypes.stream().noneMatch(resource::isResourceType)) {
            return properties;
        }
        Map<String, Object> filtered = properties;
        for (JsonPointer pointer : current.exclusions) {
            filtered = exclude(filtered, pointer);
        }
        return filtered;
    }

    private static <K> Map<K, Object> exclude(Map<K, ?> properties, JsonPointer pointer) {
        Map<K, Object> filtered = new LinkedHashMap<>(properties);
        String key = pointer.getMatchingProperty();
        JsonPointer remaining = pointer.tail();
        if (remaining.matches()) {
            filtered.entrySet().removeIf(entry -> WILDCARD.equals(key) || key.equals(entry.getKey()));
        } else {
            filtered.replaceAll((entryKey, value) -> (WILDCARD.equals(key) || key.equals(entryKey)) && value instanceof Map
                ? exclude((Map<?, ?>) value, remaining)
                : value);
        }
        return filtered;
    }

    private static final class Rules {
        private final Set<String> resourceTypes;
        private final List<JsonPointer> exclusions;

        private Rules(Configuration configuration) {
            if (configuration.resourceTypes() == null || configuration.resourceTypes().length == 0
                || configuration.excludedProperties() == null || configuration.excludedProperties().length == 0) {
                throw new IllegalArgumentException("Resource types and excluded properties must both be configured");
            }
            Set<String> types = new LinkedHashSet<>();
            for (String type : configuration.resourceTypes()) {
                if (type == null || type.trim().isEmpty()) {
                    throw new IllegalArgumentException("Resource types must not be blank");
                }
                types.add(type.trim());
            }
            List<JsonPointer> pointers = new ArrayList<>();
            for (String path : configuration.excludedProperties()) {
                if (path == null || !path.startsWith("/") || INVALID_ESCAPE.matcher(path).find()) {
                    throw new IllegalArgumentException("Excluded properties must be JSON Pointer paths with valid escapes");
                }
                JsonPointer pointer = JsonPointer.compile(path);
                for (JsonPointer segment = pointer; !segment.matches(); segment = segment.tail()) {
                    String key = segment.getMatchingProperty();
                    if (key.contains(WILDCARD) && !WILDCARD.equals(key)) {
                        throw new IllegalArgumentException("Property wildcards must occupy a complete path segment");
                    }
                }
                pointers.add(pointer);
            }
            resourceTypes = Collections.unmodifiableSet(types);
            exclusions = Collections.unmodifiableList(pointers);
        }
    }
}
