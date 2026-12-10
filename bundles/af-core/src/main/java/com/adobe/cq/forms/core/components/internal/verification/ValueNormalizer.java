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

import java.math.BigDecimal;
import java.util.Locale;

import org.jetbrains.annotations.Nullable;

/**
 * Normalises field values so a verified value and a submitted value can be compared.
 */
final class ValueNormalizer {

    private ValueNormalizer() {}

    /**
     * @param valueType
     *            string | number | date
     * @param value
     *            raw value
     * @return normalised string or {@code null} when empty / not parseable
     */
    @Nullable
    static String normalize(String valueType, @Nullable Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) {
            return null;
        }
        if ("number".equals(valueType)) {
            try {
                return new BigDecimal(s).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if ("date".equals(valueType)) {
            return s.length() >= 10 ? s.substring(0, 10) : s;
        }
        return s.replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
