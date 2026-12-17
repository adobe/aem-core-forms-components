/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2024 Adobe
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

package com.adobe.cq.forms.core.components.models.form;

import java.util.Map;

import org.osgi.annotation.versioning.ProviderType;

/**
 * This interface provides the configurations for the form container, @since 5.4.2
 */

@ProviderType
public interface FormConfigurationProvider {
    /**
     *
     * @returns Returns the url to fetch custom functions bundled as an ESM, @since 5.4.2
     */
    String getCustomFunctionModuleUrl();

    /**
     * Filters the assembled properties for JSON export without changing server-side configuration.
     *
     * @param properties the component's assembled properties
     * @return the properties to serialize
     * @since com.adobe.cq.forms.core.components.models.form 5.13.0
     */
    default Map<String, Object> filterExportedProperties(Map<String, Object> properties) {
        return properties;
    }
}
