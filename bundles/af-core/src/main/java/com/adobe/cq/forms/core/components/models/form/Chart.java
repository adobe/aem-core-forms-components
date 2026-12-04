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
package com.adobe.cq.forms.core.components.models.form;

import org.jetbrains.annotations.Nullable;
import org.osgi.annotation.versioning.ProviderType;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Common chart configuration shared by form channels.
 */
@ProviderType
public interface Chart extends FormComponent {

    /**
     * Returns the chart kind, such as line, bar or pie.
     *
     * @return the chart kind, or {@code null} if unset
     */
    @Nullable
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getChartType() {
        return null;
    }

    /**
     * Returns the dollar-prefixed data reference for the X axis, such as {@code $.rows[*].category}.
     *
     * @return the X-axis data reference, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("xAxisRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getXAxisRef() {
        return null;
    }

    /**
     * Returns the dollar-prefixed data reference for the Y axis, such as {@code $.rows[*].count}.
     *
     * @return the Y-axis data reference, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("yAxisRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getYAxisRef() {
        return null;
    }

    /**
     * Returns the chart heading, independently of the component's JCR title.
     *
     * @return the chart heading, or {@code null} if unset
     */
    @Nullable
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getChartTitle() {
        return null;
    }
}
