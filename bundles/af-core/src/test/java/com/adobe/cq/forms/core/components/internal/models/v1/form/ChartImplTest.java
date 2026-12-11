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
import java.util.Collections;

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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(AemContextExtension.class)
class ChartImplTest {

    private static final String BASE = "/form/chart";
    private static final String PATH_CHART = "/content/chart";
    private final AemContext context = FormsCoreComponentTestContext.newAemContext();

    @BeforeEach
    void setUp() {
        context.addModelsForClasses(ChartImpl.class);
        context.load().json(BASE + FormsCoreComponentTestContext.TEST_CONTENT_JSON, "/content");
    }

    @Test
    void defaultImplementationReturnsUnsetChartProperties() {
        Chart chart = new Chart() {
            @Override
            public String getFieldType() {
                return "chart";
            }
        };

        assertNull(chart.getChartType());
        assertNull(chart.getXAxisDataRef());
        assertNull(chart.getYAxisDataRef());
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
            Utils.testJSONExport(chart, BASE + "/exporter-chart.json", view);
            JsonNode json = new ObjectMapper().readTree(Utils.getJson(chart, view));
            assertEquals("line", json.path("chartType").asText());
            assertEquals("Transaction Summary", json.path("label").path("value").asText());
            assertTrue(json.path("label").path("visible").asBoolean());
            assertFalse(json.has("chartTitle"));
            assertFalse(json.has("type"));
            assertEquals("$.transactiondata.transactionTypeSummary[*].transactionType", json.path("xAxisDataRef").asText());
            assertEquals("$.transactiondata.transactionTypeSummary[*].transactionCount",
                json.path("yAxisDataRef").asText());
            assertFalse(json.has("xaxisDataRef"));
            assertFalse(json.has("yaxisDataRef"));
            JsonNode properties = json.path("properties");
            for (String property : Arrays.asList("chartType", "xAxisDataRef", "yAxisDataRef")) {
                assertFalse(properties.has(property), property + " must be top-level only");
                assertFalse(json.has("fd:" + property), property + " must be exported without the JCR prefix");
                assertFalse(properties.has("fd:" + property), property + " must not leak into custom properties");
            }
            assertEquals("preserved", properties.path("customChartMetadata").asText());
            assertTrue(properties.path("fd:dor").path("dorExclusion").asBoolean());
        }
        assertEquals("Transaction Summary", chart.getLabel().getValue());
    }

    @Test
    void exportsStandardLabelVisibilityAndRichText() throws Exception {
        Chart chart = Utils.getComponentUnderTest("/content/chart-with-rich-label", Chart.class, context);
        Utils.testJSONExport(chart, BASE + "/exporter-chart-with-rich-label.json");
        JsonNode json = new ObjectMapper().readTree(Utils.getCompleteJson(chart));

        assertEquals("<b>Transaction Summary</b>", json.path("label").path("value").asText());
        assertFalse(json.path("label").path("visible").asBoolean());
        assertTrue(json.path("label").path("richText").asBoolean());
        assertFalse(json.has("chartTitle"));
    }

    @Test
    void validatesPrintChartUiAgainstSchema() throws Exception {
        Chart chart = Utils.getComponentUnderTest(PATH_CHART, Chart.class, context);
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode json = (ObjectNode) mapper.readTree(Utils.getCompleteJson(chart));
        ObjectNode dorContainer = json.with("properties").with("fd:dor").putObject("dorContainer");
        dorContainer.put(":type", "core/fd/components/print/chartdorcontainer/v1/chartdorcontainer");
        dorContainer.put("type", "chart");
        ObjectNode chartUi = dorContainer.putObject("ui").putObject("chart");
        chartUi.put("type", "line");

        ObjectNode form = (ObjectNode) mapper.readTree(getClass().getResourceAsStream("/schema/0.15.3/form.json"));
        form.withArray("items").add(json);
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7)
            .getSchema(getClass().getResourceAsStream("/schema/0.15.3/adaptive-form.schema.json"));
        assertEquals(Collections.emptySet(), schema.validate(form));

        chartUi.put("type", 42);
        assertFalse(schema.validate(form).isEmpty());
    }

    @Test
    void omitsEmptyOrUnsetCommonPropertiesAndDefaultsFieldTypeWithoutChangingVisibility() throws Exception {
        Chart chart = Utils.getComponentUnderTest("/content/unconfigured-chart", Chart.class, context);
        Utils.testJSONExport(chart, BASE + "/exporter-unconfigured-chart.json");
        JsonNode json = new ObjectMapper().readTree(Utils.getCompleteJson(chart));

        assertEquals("chart", chart.getFieldType());
        assertTrue(chart.isVisible());
        assertEquals("", json.path("label").path("value").asText());
        assertFalse(json.has("chartTitle"));
        assertFalse(json.has("chartType"));
        assertFalse(json.has("xAxisDataRef"));
        assertFalse(json.has("yAxisDataRef"));
        assertFalse(json.path("properties").has("chartTitle"));
        assertNotNull(context.currentResource().adaptTo(ComponentExporter.class));
    }
}
