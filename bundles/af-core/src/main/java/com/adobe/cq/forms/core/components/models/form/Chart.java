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
 * {@link #getXAxisRef()} and {@link #getYAxisRef()} return data-reference strings, not the axis values themselves.
 * A renderer resolves them against the root of the supplied form data, represented by {@code $}. This model only
 * exports the references; it does not fetch data, resolve paths or validate the resolved values.
 *
 * <p>
 * Each reference must select a non-empty, one-dimensional array: category values for X and numeric values for Y.
 * Entries at the same index form one chart point, so both arrays should have the same length and ordering.
 * For example:
 *
 * <pre>
 * Data:     {"rows": [{"category": "Jan", "count": 10}, {"category": "Feb", "count": 20}]}
 * xAxisRef: $.rows[*].category  -&gt; ["Jan", "Feb"]
 * yAxisRef: $.rows[*].count     -&gt; [10, 20]
 * </pre>
 *
 * <p>
 * Supported paths start at {@code $} and use dot-separated object keys, nonnegative array indexes, {@code [*]}
 * array wildcards, or single- or double-quoted bracket keys such as {@code $['monthly.rows'][0].count}.
 * A path may also select an array directly, for example {@code $.categories}. These references are not arbitrary
 * JSONPath expressions: filters, slices, recursive descent, escaped quoted keys and relative paths are unsupported.
 * Wildcards preserve order and missing entries as {@code null}; nested arrays are not flattened.
 *
 * <p>
 * The current print renderer skips chart-image generation if either reference is missing, invalid, unresolved,
 * or selects {@code null}, a primitive, an object or an empty array. It leaves the chart node unchanged.
 * For unequal array lengths, only the shared index range is used. X entries are converted to strings; Y entries
 * may be numbers or numeric strings. A {@code null} or nonnumeric Y entry discards the whole paired point.
 * If no usable points remain, image generation is skipped. This fallback does not define the behavior of other
 * rendering implementations.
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
     * Returns the root-relative data reference selecting the X-axis category array, such as {@code $.rows[*].category}.
     * The resolved array is paired by index with the array selected by {@link #getYAxisRef()}.
     *
     * @return the X-axis data-reference string, not the resolved array, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("xAxisRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getXAxisRef() {
        return null;
    }

    /**
     * Returns the root-relative data reference selecting the Y-axis numeric array, such as {@code $.rows[*].count}.
     * The resolved array is paired by index with the array selected by {@link #getXAxisRef()}.
     *
     * @return the Y-axis data-reference string, not the resolved array, or {@code null} if unset
     */
    @Nullable
    @JsonProperty("yAxisRef")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    default String getYAxisRef() {
        return null;
    }

}
