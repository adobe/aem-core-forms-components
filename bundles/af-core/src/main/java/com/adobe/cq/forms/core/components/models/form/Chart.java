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
 *
 * <p>
 * {@code xAxisDataRef} is a data reference pointing to category labels in the supplied form data;
 * {@code yAxisDataRef} points to their numeric values. These properties contain paths, not the data itself.
 * {@code $} means the root of the supplied data.
 *
 * <p>
 * Both paths must resolve to non-empty arrays. Supply one category label for each numeric value, in the same order.
 * Values at matching positions form a chart point. For example:
 *
 * <pre>
 * Data:         {"rows": [{"category": "Jan", "count": 10}, {"category": "Feb", "count": 20}]}
 * xAxisDataRef: $.rows[*].category  -&gt; ["Jan", "Feb"]
 * yAxisDataRef: $.rows[*].count     -&gt; [10, 20]
 * </pre>
 *
 * <p>
 * This model only exports the paths; a renderer resolves them against the data.
 * The current print renderer skips chart-image generation if either path is missing or invalid,
 * or resolves to a primitive, an object, {@code null} or an empty array. It leaves the chart node unchanged.
 */
@ProviderType
public interface Chart extends Base {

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
     * Returns the data-reference path to the chart's category labels in the supplied form data.
     * For example, {@code $.rows[*].category} selects an array such as {@code ["Jan", "Feb"]}.
     * Each label is paired with the Y-axis value at the same position; see {@link #getYAxisDataRef()}.
     *
     * @return the path to the category array, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("xAxisDataRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getXAxisDataRef() {
        return null;
    }

    /**
     * Returns the data-reference path to the chart's numeric values in the supplied form data.
     * For example, {@code $.rows[*].count} selects an array such as {@code [10, 20]}.
     * Each value is paired with the X-axis label at the same position; see {@link #getXAxisDataRef()}.
     *
     * @return the path to the numeric array, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("yAxisDataRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getYAxisDataRef() {
        return null;
    }

}
