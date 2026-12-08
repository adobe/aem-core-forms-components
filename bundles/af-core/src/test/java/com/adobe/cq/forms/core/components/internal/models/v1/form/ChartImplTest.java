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
package com.adobe.cq.forms.core.components.internal.models.v1.form;

import java.util.Arrays;

import org.apache.sling.api.resource.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.adobe.cq.export.json.ComponentExporter;
import com.adobe.cq.forms.core.Utils;
import com.adobe.cq.forms.core.components.internal.form.FormConstants;
import com.adobe.cq.forms.core.components.models.form.Chart;
import com.adobe.cq.forms.core.components.views.Views;
import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(AemContextExtension.class)
class ChartImplTest {

    private static final String PATH_CHART = "/content/chart";
    private final AemContext context = FormsCoreComponentTestContext.newAemContext();

    @BeforeEach
    void setUp() {
        context.addModelsForClasses(ChartImpl.class);
        context.create().resource(PATH_CHART, "sling:resourceType", FormConstants.RT_FD_FORM_CHART_V1, "name",
                "transactionChart", "fieldType", "chart", "jcr:title", "Component title", "fd:chartTitle",
                "Transaction Summary", "fd:chartType", "line", "fd:xAxisRef",
                "$.transactiondata.transactionTypeSummary[*].transactionType", "fd:yAxisRef",
                "$.transactiondata.transactionTypeSummary[*].transactionCount", "customChartMetadata", "preserved",
                "dorExclusion", true);
    }

    @Test
    void adaptsAndSelectsExporterWithoutAComponentDefinition() {
        Chart chart = Utils.getComponentUnderTest(PATH_CHART, Chart.class, context);

        assertEquals("chart", chart.getFieldType());
        assertEquals(FormConstants.RT_FD_FORM_CHART_V1, chart.getExportedType());
        assertTrue(context.currentResource().adaptTo(ComponentExporter.class) instanceof Chart);
        assertTrue(context.request().adaptTo(ComponentExporter.class) instanceof Chart);
        assertNull(context.resourceResolver().getResource("/apps/" + FormConstants.RT_FD_FORM_CHART_V1));
        assertNull(context.resourceResolver().getResource("/libs/" + FormConstants.RT_FD_FORM_CHART_V1));
    }

    @Test
    void exportsCommonPropertiesInAuthorPublishAndDorViews() throws Exception {
        Chart chart = Utils.getComponentUnderTest(PATH_CHART, Chart.class, context);
        for (Class<? extends Views.Publish> view : Arrays.asList(Views.Author.class, Views.Publish.class,
                Views.DoR.class)) {
            JsonNode json = new ObjectMapper().readTree(Utils.getJson(chart, view));
            assertEquals("line", json.path("chartType").asText());
            assertEquals("Transaction Summary", json.path("chartTitle").asText());
            assertEquals("$.transactiondata.transactionTypeSummary[*].transactionType", json.path("xAxisRef").asText());
            assertEquals("$.transactiondata.transactionTypeSummary[*].transactionCount",
                    json.path("yAxisRef").asText());
            assertFalse(json.has("xaxisRef"));
            assertFalse(json.has("yaxisRef"));
            JsonNode properties = json.path("properties");
            for (String property : Arrays.asList("chartType", "chartTitle", "xAxisRef", "yAxisRef")) {
                assertFalse(properties.has(property), property + " must be top-level only");
                assertFalse(json.has("fd:" + property), property + " must be exported without the JCR prefix");
                assertFalse(properties.has("fd:" + property), property + " must not leak into custom properties");
            }
            assertEquals("preserved", properties.path("customChartMetadata").asText());
            assertTrue(properties.path("fd:dor").path("dorExclusion").asBoolean());
        }
        assertEquals("Component title", context.currentResource().getValueMap().get("jcr:title"));
    }

    @Test
    void omitsEmptyOrUnsetCommonPropertiesAndDefaultsFieldTypeWithoutChangingVisibility() throws Exception {
        Resource resource = context.create().resource("/content/unconfigured-chart", "sling:resourceType",
                FormConstants.RT_FD_FORM_CHART_V1, "name", "unconfiguredChart", "fd:chartTitle", "");
        Chart chart = Utils.getComponentUnderTest(resource.getPath(), Chart.class, context);
        JsonNode json = new ObjectMapper().readTree(Utils.getCompleteJson(chart));

        assertEquals("chart", chart.getFieldType());
        assertTrue(chart.isVisible());
        assertFalse(json.has("chartTitle"));
        assertFalse(json.has("chartType"));
        assertFalse(json.has("xAxisRef"));
        assertFalse(json.has("yAxisRef"));
        assertFalse(json.path("properties").has("chartTitle"));
        assertNotNull(resource.adaptTo(ComponentExporter.class));
    }
}
