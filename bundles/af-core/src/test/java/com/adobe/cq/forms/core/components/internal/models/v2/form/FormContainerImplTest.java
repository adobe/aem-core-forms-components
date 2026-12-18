/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2022 Adobe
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
package com.adobe.cq.forms.core.components.internal.models.v2.form;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.apache.http.StatusLine;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.osgi.services.HttpClientBuilderFactory;
import org.apache.sling.api.resource.ModifiableValueMap;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.i18n.ResourceBundleProvider;
import org.apache.sling.testing.mock.sling.MockResourceBundle;
import org.apache.sling.testing.mock.sling.MockResourceBundleProvider;
import org.apache.sling.testing.mock.sling.servlet.MockSlingHttpServletRequest;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.adobe.aemds.guide.service.GuideLocalizationService;
import com.adobe.aemds.guide.utils.GuideConstants;
import com.adobe.cq.export.json.ComponentExporter;
import com.adobe.cq.export.json.SlingModelFilter;
import com.adobe.cq.forms.core.Utils;
import com.adobe.cq.forms.core.components.internal.form.FeatureToggleConstants;
import com.adobe.cq.forms.core.components.internal.form.FormConstants;
import com.adobe.cq.forms.core.components.internal.form.ModelExportExclusionPolicy;
import com.adobe.cq.forms.core.components.internal.form.ReservedProperties;
import com.adobe.cq.forms.core.components.models.form.AutoSaveConfiguration;
import com.adobe.cq.forms.core.components.models.form.FieldType;
import com.adobe.cq.forms.core.components.models.form.FormClientLibManager;
import com.adobe.cq.forms.core.components.models.form.FormConfigurationProvider;
import com.adobe.cq.forms.core.components.models.form.FormContainer;
import com.adobe.cq.forms.core.components.models.form.FormMetaData;
import com.adobe.cq.forms.core.components.models.form.FormStructureParser;
import com.adobe.cq.forms.core.components.models.form.TextInput;
import com.adobe.cq.forms.core.components.models.form.ThankYouOption;
import com.adobe.cq.forms.core.components.views.Views;
import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import com.day.cq.i18n.I18n;
import com.day.cq.wcm.api.NameConstants;
import com.day.cq.wcm.api.Page;
import com.day.cq.wcm.api.PageManager;
import com.day.cq.wcm.foundation.model.export.AllowedComponentsExporter;
import com.day.cq.wcm.msm.api.MSMNameConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(AemContextExtension.class)
public class FormContainerImplTest {
    private static final String BASE = "/form/formcontainer";
    private static final String CONTENT_PAGE_ROOT = "/content/forms/af/demo";
    private static final String CONTENT_ROOT = CONTENT_PAGE_ROOT + "/jcr:content";
    private static final String CONTENT_DAM_ROOT = "/content/dam/formsanddocuments/demo";
    private static final String PATH_FORM_1 = CONTENT_ROOT + "/formcontainerv2";
    private static final String PATH_FORM_SUBMISSION_VIEW = CONTENT_ROOT + "/formcontainer-submissionView";
    private static final String PATH_UE_FORM_WITH_SPREADSHEET_SUBMISSION = CONTENT_ROOT
        + "/formContainer-ue-form-spreadsheet-submission";
    private static final String PATH_UE_FORM_REST_SUBMISSION = CONTENT_ROOT
        + "/formContainer-ue-form-rest-submission";
    private static final String PATH_CC_FORM_SPREADSHEET_SUBMISSION = CONTENT_ROOT
        + "/formContainer-cc-form-spreadsheet-submission";
    private static final String PATH_CC_FORM_REST_SUBMISSION = CONTENT_ROOT
        + "/formContainer-cc-form-rest-submission";
    private static final String PATH_FORM_WITH_FRAGMENT = CONTENT_ROOT + "/formcontainerv2-with-fragment";

    private static final String PATH_FORM_WITHOUT_FIELDTYPE = CONTENT_ROOT + "/formcontainerv2-without-fieldtype";
    private static final String PATH_FORM_WITH_AUTO_SAVE = CONTENT_ROOT + "/formcontainerv2WithAutoSave";
    private static final String PATH_FORM_WITH_CHANGE_EVENT = CONTENT_ROOT + "/formcontainerv2ChangeEventBehaviour";
    private static final String PATH_FORM_WITH_SSV = CONTENT_ROOT + "/formcontainerv2-with-ssv";
    private static final String PATH_FORM_SSV_DISABLED = CONTENT_ROOT + "/formcontainerv2-ssv-disabled";
    private static final String PATH_FORM_1_WITHOUT_REDIRECT = CONTENT_ROOT + "/formcontainerv2WithoutRedirect";
    private static final String CONTENT_FORM_WITHOUT_PREFILL_ROOT = "/content/forms/af/formWithoutPrefill";
    private static final String PATH_FORM_WITHOUT_PREFILL = CONTENT_FORM_WITHOUT_PREFILL_ROOT + "/formcontainerv2WithoutPrefill";
    private static final String PATH_FORM_WITH_SPEC = CONTENT_FORM_WITHOUT_PREFILL_ROOT + "/formcontainerv2withspecversion";
    private static final String LIB_FORM_CONTAINER = "/libs/core/fd/components/form/container/v2/container";

    protected static final String SITES_PATH = "/content/exampleSite";
    protected static final String SITES_LANG_PATH = "/content/th/exampleSite";
    protected static final String FORM_CONTAINER_PATH_IN_SITES = SITES_PATH + "/jcr:content/root/sitecontainer/formcontainer";
    protected static final String FORM_CONTAINER_PATH_WITH_LANGUAGE_IN_SITES = SITES_LANG_PATH
        + "/jcr:content/root/sitecontainer/formcontainer";

    protected static final String AF_PATH = "/content/forms/af/testAf";
    private static final String SS_EMAIL = "email";
    private static final String SS_SPREADSHEET = "spreadsheet";

    private static final String PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN = "/content/forms/af/demo/jcr:content/formcontainerv2-excludeFromDoRIfHidden";

    private final AemContext context = FormsCoreComponentTestContext.newAemContext();

    @BeforeEach
    void setUp() {
        context.load().json(BASE + "/test-localization-content.json", CONTENT_DAM_ROOT); // required for localization
        context.load().json(BASE + "/test-page-content.json", CONTENT_PAGE_ROOT); // required for localization since we traverse the
                                                                                  // resource up to find page
        context.load().json(BASE + "/test-lib-form-container.json", LIB_FORM_CONTAINER); // required since v2 container resource type should
                                                                                         // be v1 for localization to work
        context.load().json(BASE + "/test-forms-in-sites.json", SITES_PATH);
        context.load().json(BASE + "/test-forms-in-sites.json", SITES_LANG_PATH);
        context.load().json(BASE + "/test-content.json", CONTENT_FORM_WITHOUT_PREFILL_ROOT);

        context.registerService(SlingModelFilter.class, new SlingModelFilter() {

            private final Set<String> IGNORED_NODE_NAMES = new HashSet<String>() {
                {
                    add(NameConstants.NN_RESPONSIVE_CONFIG);
                    add(MSMNameConstants.NT_LIVE_SYNC_CONFIG);
                    add("cq:annotations");
                }
            };

            @Override
            public Map<String, Object> filterProperties(Map<String, Object> map) {
                return map;
            }

            @Override
            public Iterable<Resource> filterChildResources(Iterable<Resource> childResources) {
                return StreamSupport
                    .stream(childResources.spliterator(), false)
                    .filter(r -> !IGNORED_NODE_NAMES.contains(r.getName()))
                    .collect(Collectors.toList());
            }
        });
    }

    @Test
    void testExportedType() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("core/fd/components/form/container/v2/container", formContainer.getExportedType());
        FormContainer formContainerMock = mock(FormContainer.class);
        Mockito.when(formContainerMock.getExportedType()).thenCallRealMethod();
        assertEquals("", formContainerMock.getExportedType());
    }

    @Test
    void testGetId() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getId());
        assertEquals("L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", formContainer.getId());
    }

    @Test
    void testGetIdForSitePage() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(FORM_CONTAINER_PATH_IN_SITES, FormContainer.class, context);
        assertNotNull(formContainer.getId());
        assertEquals("L2NvbnRlbnQvZXhhbXBsZVNpdGUvamNyOmNvbnRlbnQvcm9vdC9zaXRlY29udGFpbmVyL2Zvcm1jb250YWluZXI=", formContainer.getId());
    }

    @Test
    void testGetAdaptiveFormCustomVersion() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_SPEC, FormContainer.class, context);
        assertNotNull(formContainer.getAdaptiveFormVersion());
        assertEquals("x.y.z", formContainer.getAdaptiveFormVersion());
    }

    @Test
    void testGetAdaptiveFormDefaultVersion() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getAdaptiveFormVersion());
        assertEquals("0.15.3", formContainer.getAdaptiveFormVersion());
    }

    @Test
    void testGetPageLangForSitePage() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(FORM_CONTAINER_PATH_WITH_LANGUAGE_IN_SITES, FormContainer.class, context);
        assertNotNull(formContainer.getContainingPageLang());
        assertEquals("th", formContainer.getContainingPageLang());
    }

    @Test
    void testGetAction() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", formContainer.getAction());
    }

    @Test
    void testGetActionForSitePage() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(FORM_CONTAINER_PATH_IN_SITES, FormContainer.class, context);
        assertEquals("/adobe/forms/af/submit/L2NvbnRlbnQvZXhhbXBsZVNpdGUvamNyOmNvbnRlbnQvcm9vdC9zaXRlY29udGFpbmVyL2Zvcm1jb250YWluZXI=",
            formContainer.getAction());
    }

    @Test
    void testGetDataUrl() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", formContainer
            .getDataUrl());
    }

    @Test
    void testGetActionWithResourceResolverMapping() throws Exception {
        // Create a spy of the resource resolver to mock the map method
        org.apache.sling.api.resource.ResourceResolver resourceResolver = Mockito.spy(context.resourceResolver());

        // Mock the map method to return a mapped path
        String originalPath = "/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        String mappedPath = "/content/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        Mockito.when(resourceResolver.map("/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==")).thenReturn(mappedPath);

        // Set the mocked resource resolver in the context
        context.registerService(org.apache.sling.api.resource.ResourceResolver.class, resourceResolver);

        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        String action = formContainer.getAction();

        // Verify that the mapped path is used in the action URL
        assertTrue(action.contains(mappedPath));

        // Verify that the map method was called with the correct path (called during mock setup + actual execution)
        Mockito.verify(resourceResolver, times(2)).map("/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==");
    }

    @Test
    void testGetDataUrlWithResourceResolverMapping() throws Exception {
        // Create a spy of the resource resolver to mock the map method
        org.apache.sling.api.resource.ResourceResolver resourceResolver = Mockito.spy(context.resourceResolver());

        // Mock the map method to return a mapped path
        String originalPath = "/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        String mappedPath = "/content/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        Mockito.when(resourceResolver.map("/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==")).thenReturn(mappedPath);

        // Set the mocked resource resolver in the context
        context.registerService(org.apache.sling.api.resource.ResourceResolver.class, resourceResolver);

        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        String dataUrl = formContainer.getDataUrl();

        // Verify that the mapped path is used in the data URL
        assertTrue(dataUrl.contains(mappedPath));
        assertEquals(mappedPath, dataUrl);

        // Verify that the map method was called with the correct path (called during mock setup + actual execution)
        Mockito.verify(resourceResolver, times(2)).map("/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==");
    }

    @Test
    void testResourceResolverMappingIdentityWhenNoMapping() throws Exception {
        // Test the case where resourceResolver.map() returns the same path (no mapping configured)
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);

        String action = formContainer.getAction();
        String dataUrl = formContainer.getDataUrl();

        // These should match the original expected values when no mapping is applied
        assertEquals("/adobe/forms/af/submit/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", action);
        assertEquals("/adobe/forms/af/data/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", dataUrl);
    }

    @Test
    void testGetDorProperties() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("generate", formContainer.getDorProperties().get("dorType"));
        assertEquals("xyz", formContainer.getDorProperties().get("dorTemplateRef"));
    }

    @Test
    void testGetIdWithFormRenderingInsideEmbedContainer() throws Exception {
        FormContainer formContainer = getFormContainerWithLocaleUnderTest(FORM_CONTAINER_PATH_IN_SITES);
        assertNotNull(formContainer.getId());
    }

    @Test
    void testGetLocalizedValue() throws Exception {
        FormContainer formContainer = getFormContainerWithLocaleUnderTest(PATH_FORM_1);
        TextInput textInput = (TextInput) formContainer.getItems().stream()
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
        // assertEquals("dummy 1", textInput.getDescription());
    }

    @Test
    void testFormContainerWithI18nSetter() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        MockResourceBundleProvider bundleProvider = (MockResourceBundleProvider) context.getService(ResourceBundleProvider.class);
        MockResourceBundle resourceBundle = (MockResourceBundle) bundleProvider.getResourceBundle(
            "/content/dam/formsanddocuments/demo/jcr:content/dictionary", new Locale("de"));
        resourceBundle.putAll(new HashMap<String, String>() {
            {
                put("guideContainer##textinput##description##5648", "dummy 1");
            }
        });
        I18n i18n = new I18n(resourceBundle);
        formContainer.setI18n(i18n);
        TextInput textInput = (TextInput) formContainer.getItems().stream()
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
        assertEquals("dummy", textInput.getDescription()); // just a dummy test to make sure i18n is set correctly in the resource hierarchy
    }

    @Test
    void testJSONExport() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_FORM_1));
    }

    @Test
    void testJSONExportWithChangeEventBehaviour() throws Exception {
        context.load().json(BASE + "/test-content-change-event-behaviour.json", PATH_FORM_WITH_CHANGE_EVENT);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_CHANGE_EVENT, FormContainer.class, context);
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_FORM_WITH_CHANGE_EVENT));
    }

    @Test
    void testJSONExportWithAutoSaveEnable() throws Exception {
        context.load().json(BASE + "/test-content-auto-save.json", PATH_FORM_WITH_AUTO_SAVE);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_AUTO_SAVE,
            FormContainer.class, context);
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_FORM_WITH_AUTO_SAVE));
    }

    @Test
    void testGetThankYouMessage() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getThankYouMessage());
        assertEquals("Thank you for submitting.", formContainer.getThankYouMessage());
    }

    @Test
    void testGetThankYouOption() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getThankYouOption());
        assertEquals(ThankYouOption.MESSAGE, formContainer.getThankYouOption());
    }

    @Test
    void testGetRedirectUrl() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getRedirectUrl());
        assertEquals("/content/wknd.html", formContainer.getRedirectUrl());
    }

    @Test
    void testGetPrefillService() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNotNull(formContainer.getPrefillService());
        assertEquals("FDM", formContainer.getPrefillService());
    }

    @Test
    void testGetRoleAttribute() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(formContainer.getRoleAttribute(), "test-role-attribute");
    }

    @Test
    void testGetContextPath() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(formContainer.getRedirectUrl(), "/content/wknd.html");
        // Test with contextPath set
        formContainer.setContextPath("/test");
        assertEquals(formContainer.getRedirectUrl(), "/test/content/wknd.html");
    }

    @Test
    void testGetContextPathWithDefaultRedirect() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1_WITHOUT_REDIRECT, FormContainer.class, context);
        assertEquals(formContainer.getRedirectUrl(),
            "/content/forms/af/demo/jcr:content/formcontainerv2WithoutRedirect.guideThankYouPage.html");
        // Test with contextPath set
        formContainer.setContextPath("/test");
        assertEquals(formContainer.getRedirectUrl(),
            "/test/content/forms/af/demo/jcr:content/formcontainerv2WithoutRedirect.guideThankYouPage.html");
    }

    @Test
    void testGetGridClassNames() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getGridClassNames());
    }

    @Test
    void testGetColumnClassNames() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(formContainer.getColumnClassNames().isEmpty(), true);
    }

    @Test
    void testGetColumnCount() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(formContainer.getColumnCount(), 0);
    }

    @Test
    void testGetAppliedCSSClass() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getAppliedCssClasses());
    }

    @Test
    void testGetExportedAllowedComponents() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getExportedAllowedComponents());
    }

    @Test
    void testGetParentPagePathForForm() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(formContainer.getParentPagePath(), "/content/forms/af/demo");
    }

    @Test
    void testGetParentPagePathInSites() throws Exception {
        FormContainer formContainerInSites = Utils.getComponentUnderTest(FORM_CONTAINER_PATH_IN_SITES, FormContainer.class, context);
        assertEquals(formContainerInSites.getParentPagePath(), SITES_PATH);
    }

    @Test
    void testVisit() throws Exception {
        Consumer<ComponentExporter> callback = mock(Consumer.class);
        // Get the JSON form representation using Utils.getComponentUnderTest
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);

        // Call the visit method on the formContainer
        formContainer.visit(callback);

        // Verify that the callback consumer was called with the expected components
        ArgumentCaptor<ComponentExporter> captor = ArgumentCaptor.forClass(ComponentExporter.class);
        verify(callback, times(1)).accept(captor.capture());

    }

    private FormContainer getFormContainerWithLocaleUnderTest(String resourcePath) throws Exception {
        context.currentResource(resourcePath);
        // added this since AF API expects this to be present
        GuideLocalizationService guideLocalizationService = context.registerService(GuideLocalizationService.class,
            mock(GuideLocalizationService.class));
        Mockito.when(guideLocalizationService.getSupportedLocales()).thenReturn(new String[] { "en", "de" });
        MockResourceBundleProvider bundleProvider = (MockResourceBundleProvider) context.getService(ResourceBundleProvider.class);
        MockResourceBundle resourceBundle = (MockResourceBundle) bundleProvider.getResourceBundle(
            "/content/dam/formsanddocuments/demo/jcr:content/dictionary", new Locale("de"));
        resourceBundle.putAll(new HashMap<String, String>() {
            {
                put("guideContainer##textinput##description##5648", "dummy 1");
            }
        });
        MockSlingHttpServletRequest request = context.request();
        request.setAttribute("formRenderingInsideEmbedContainer", "");
        Map<String, Object> paramMap = new HashMap<>();
        paramMap.put(GuideConstants.AF_LANGUAGE_PARAMETER, "de");
        request.setParameterMap(paramMap);
        Utils.disableLocaleFeatureToggleLookup(request);
        context.currentResource().adaptTo(FormContainer.class);
        return request.adaptTo(FormContainer.class);
    }

    private FormContainer getFormContainerWithRTLLocaleUnderTest(String resourcePath) throws Exception {
        context.currentResource(resourcePath);
        // added this since AF API expects this to be present
        GuideLocalizationService guideLocalizationService = context.registerService(GuideLocalizationService.class,
            mock(GuideLocalizationService.class));
        Mockito.when(guideLocalizationService.getSupportedLocales()).thenReturn(new String[] { "en", "ar-ae" });
        MockResourceBundleProvider bundleProvider = (MockResourceBundleProvider) context.getService(ResourceBundleProvider.class);
        MockResourceBundle resourceBundleRTL = (MockResourceBundle) bundleProvider.getResourceBundle(
            "/content/dam/formsanddocuments/demo/jcr:content/dictionary", new Locale("ar-ae"));
        resourceBundleRTL.putAll(new HashMap<String, String>() {
            {
                put("guideContainer##textinput##description##5648", "dummy 1");
            }
        });
        MockSlingHttpServletRequest request = context.request();
        Map<String, Object> paramMap = new HashMap<>();
        paramMap.put(GuideConstants.AF_LANGUAGE_PARAMETER, "ar-ae");
        request.setParameterMap(paramMap);
        Utils.disableLocaleFeatureToggleLookup(request);
        context.currentResource().adaptTo(FormContainer.class);
        return request.adaptTo(FormContainer.class);
    }

    @Test
    void testGetName() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getName());
    }

    @Test
    public void testRequestAttributeIfContainerPageDifferent() {
        Resource resource = Mockito.mock(Resource.class);
        Mockito.when(resource.getValueMap()).thenReturn(ValueMap.EMPTY);
        Page afPage = Mockito.mock(Page.class);
        Mockito.when(afPage.getPath()).thenReturn(AF_PATH);
        PageManager pageManager = Mockito.mock(PageManager.class);
        Mockito.when(pageManager.getContainingPage(resource)).thenReturn(afPage);
        Page sitePage = Mockito.mock(Page.class);
        Mockito.when(sitePage.getPath()).thenReturn("/content/examplepage");
        Mockito.when(sitePage.getPageManager()).thenReturn(pageManager);
        MockSlingHttpServletRequest request = context.request();

        FormContainerImpl formContainerImpl = new FormContainerImpl();
        Utils.setInternalState(formContainerImpl, "request", request);
        Method initMethod = Utils.getPrivateMethod(FormContainerImpl.class, "initFormContainerModel");
        try {
            // Test when currentPage is null
            initMethod.invoke(formContainerImpl);
            Assertions.assertNull(request.getAttribute(FormConstants.REQ_ATTR_REFERENCED_PATH));
            Utils.setInternalState(formContainerImpl, "currentPage", sitePage);
            // Test when resource is not set somehow
            initMethod.invoke(formContainerImpl);
            Assertions.assertNull(request.getAttribute(FormConstants.REQ_ATTR_REFERENCED_PATH));
            Utils.setInternalState(formContainerImpl, "resource", resource);
            initMethod.invoke(formContainerImpl);
            String referencePage = (String) request.getAttribute(FormConstants.REQ_ATTR_REFERENCED_PATH);
            Assertions.assertEquals(referencePage, AF_PATH, "Reference page should be set to the AF page");
        } catch (Exception e) {
            fail("initFormContainerModel method should have invoked");
        }
    }

    @Test
    void testGetFormDataEnabledWhenPrefillServiceIsSet() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertTrue(Boolean.valueOf(formContainer.getProperties().get(FormContainerImpl.FD_FORM_DATA_ENABLED).toString()));
    }

    @Test
    void testGetFormDataEnabledWhenDataRefIsSet() throws Exception {
        MockSlingHttpServletRequest request = context.request();
        Map<String, Object> tempMap = new HashMap<>();
        tempMap.put(GuideConstants.AF_DATA_REF, "abc");
        request.setParameterMap(tempMap);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITHOUT_PREFILL, FormContainer.class, context);
        assertTrue(Boolean.valueOf(formContainer.getProperties().get(FormContainerImpl.FD_FORM_DATA_ENABLED).toString()));
        // reset the parameter map
        request.setParameterMap(new HashMap<>());
    }

    @Test
    void testDraftIdPropertyWhenDataRefIsSet() throws Exception {
        MockSlingHttpServletRequest request = context.request();
        Map<String, Object> tempMap = new HashMap<>();
        tempMap.put(GuideConstants.AF_DATA_REF, "service://FP/draft/KH5DOFY2RMWVOOVREE324MRXIY");
        request.setParameterMap(tempMap);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITHOUT_PREFILL, FormContainer.class, context);
        assertEquals("KH5DOFY2RMWVOOVREE324MRXIY", formContainer.getProperties().get(ReservedProperties.FD_DRAFT_ID));
        // reset the parameter map
        request.setParameterMap(new HashMap<>());
    }

    @Test
    void testDraftIdPropertyWhenDraftIdIsNotPresentInDataRef() throws Exception {
        MockSlingHttpServletRequest request = context.request();
        Map<String, Object> tempMap = new HashMap<>();
        tempMap.put(GuideConstants.AF_DATA_REF, "service://FP/draft");
        request.setParameterMap(tempMap);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITHOUT_PREFILL, FormContainer.class, context);
        assertNull(formContainer.getProperties().get(ReservedProperties.FD_DRAFT_ID));
        // reset the parameter map
        request.setParameterMap(new HashMap<>());
    }

    @Test
    void testGetFormDataDisabled() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITHOUT_PREFILL, FormContainer.class, context);
        assertFalse(Boolean.valueOf(formContainer.getProperties().get(FormContainerImpl.FD_FORM_DATA_ENABLED).toString()));
    }

    @Test
    public void testAddClientLibRef() {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1,
            FormContainer.class, context);
        FormClientLibManager formClientLibManager = context.request().adaptTo(FormClientLibManager.class);
        List<String> clientLibs = formClientLibManager.getClientLibRefList();
        assertEquals(1, clientLibs.size());
        assertEquals("abc", clientLibs.get(0));
    }

    @Test
    public void testGetLanguageDirection() throws Exception {
        FormContainer formContainer = getFormContainerWithRTLLocaleUnderTest(PATH_FORM_1);
        assertEquals("rtl", formContainer.getLanguageDirection());

        FormContainer formContainerLtr = getFormContainerWithLocaleUnderTest(PATH_FORM_1);
        assertEquals("ltr", formContainer.getLanguageDirection());
    }

    @Test
    void testNoFieldType() {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITHOUT_FIELDTYPE, FormContainer.class, context);
        assertEquals(FieldType.FORM.getValue(), formContainer.getFieldType());
    }

    @Test
    public void testGetIsHamburgerMenuEnabled() {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertFalse(Boolean.valueOf(formContainer.getIsHamburgerMenuEnabled().toString()));
    }

    /**
     * When FT_ALLOW_MULTIPLE_FIELDS_IN_WHEN is enabled, the form container exports
     * {@code fd:changeEventBehaviour="deps"} on its own (previously injected by the
     * CoreComponentCustomPropertiesProvider addon).
     */
    @Test
    void testChangeEventBehaviourFromToggle() throws Exception {
        System.setProperty(FeatureToggleConstants.FT_ALLOW_MULTIPLE_FIELDS_IN_WHEN, "true");
        try {
            FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
            assertEquals("deps", formContainer.getProperties().get(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR));
        } finally {
            System.clearProperty(FeatureToggleConstants.FT_ALLOW_MULTIPLE_FIELDS_IN_WHEN);
        }
    }

    /**
     * When the toggle is disabled, {@code fd:changeEventBehaviour} is not exported (unless set on the node).
     */
    @Test
    void testChangeEventBehaviourAbsentWhenToggleDisabled() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getProperties().get(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR));
    }

    @Test
    void testGetChangeEventBehaviourFromNode() throws Exception {
        Resource resource = context.resourceResolver().getResource(PATH_FORM_1);
        resource.adaptTo(ModifiableValueMap.class).put(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR, "deps");
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("deps", formContainer.getProperties().get(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR));
    }

    @Test
    void testNodeChangeEventBehaviourOverridesToggleDefault() throws Exception {
        System.setProperty(FeatureToggleConstants.FT_ALLOW_MULTIPLE_FIELDS_IN_WHEN, "true");
        try {
            Resource resource = context.resourceResolver().getResource(PATH_FORM_1);
            resource.adaptTo(ModifiableValueMap.class).put(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR, "node-deps");
            FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
            // node value wins over the toggle-driven default
            assertEquals("node-deps", formContainer.getProperties().get(ReservedProperties.FD_CHANGE_EVENT_BEHAVIOUR));
        } finally {
            System.clearProperty(FeatureToggleConstants.FT_ALLOW_MULTIPLE_FIELDS_IN_WHEN);
        }
    }

    @Test
    void testGetSetPropertyBehaviourFromNode() throws Exception {
        Resource resource = context.resourceResolver().getResource(PATH_FORM_1);
        resource.adaptTo(ModifiableValueMap.class).put(ReservedProperties.FD_SET_PROPERTY_BEHAVIOUR, "eager");
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("eager", formContainer.getProperties().get(ReservedProperties.FD_SET_PROPERTY_BEHAVIOUR));
    }

    @Test
    void testSetPropertyBehaviourAbsentWhenNotAuthored() throws Exception {
        // No node value and no toggle-driven default — the runtime falls back to "async".
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertNull(formContainer.getProperties().get(ReservedProperties.FD_SET_PROPERTY_BEHAVIOUR));
    }

    @Test
    void testWebMcpEnabledAbsentWhenNotAuthored() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertFalse(formContainer.getProperties().containsKey(ReservedProperties.FD_WEB_MCP_ENABLED));
        JsonNode properties = new ObjectMapper().readTree(Utils.getJson(formContainer, Views.Publish.class)).get("properties");
        assertFalse(properties.has(ReservedProperties.FD_WEB_MCP_ENABLED));
    }

    @Test
    void testWebMcpEnabledFromNode() throws Exception {
        assertWebMcpEnabledExport(true, true);
    }

    @Test
    void testWebMcpDisabledFromNode() throws Exception {
        assertWebMcpEnabledExport(false, false);
    }

    @Test
    void testWebMcpEnabledFromStringNode() throws Exception {
        assertWebMcpEnabledExport("true", true);
    }

    @Test
    void testWebMcpDisabledFromStringNode() throws Exception {
        assertWebMcpEnabledExport("false", false);
    }

    private void assertWebMcpEnabledExport(Object authoredValue, boolean enabled) throws Exception {
        Resource resource = context.resourceResolver().getResource(PATH_FORM_1);
        resource.adaptTo(ModifiableValueMap.class).put(ReservedProperties.FD_WEB_MCP_ENABLED, authoredValue);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals(enabled, formContainer.getProperties().get(ReservedProperties.FD_WEB_MCP_ENABLED));
        JsonNode property = new ObjectMapper().readTree(Utils.getJson(formContainer, Views.Publish.class))
            .get("properties").get(ReservedProperties.FD_WEB_MCP_ENABLED);
        assertNotNull(property);
        assertTrue(property.isBoolean());
        assertEquals(enabled, property.booleanValue());
    }

    @Test
    void testCustomFunctionUrl() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        assertEquals("/adobe/forms/af/customfunctions/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==", formContainer.getCustomFunctionUrl());
    }

    @Test
    void testGetCustomFunctionUrlWithResourceResolverMapping() throws Exception {
        // Create a spy of the resource resolver to mock the map method
        org.apache.sling.api.resource.ResourceResolver resourceResolver = Mockito.spy(context.resourceResolver());

        // Mock the map method to return a mapped path
        String originalPath = "/adobe/forms/af/customfunctions/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        String mappedPath = "/content/adobe/forms/af/customfunctions/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==";
        Mockito.when(resourceResolver.map("/adobe/forms/af/customfunctions/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==")).thenReturn(mappedPath);

        // Set the mocked resource resolver in the context
        context.registerService(org.apache.sling.api.resource.ResourceResolver.class, resourceResolver);

        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        String customFunctionUrl = formContainer.getCustomFunctionUrl();

        // Verify that the mapped path is used in the custom function URL
        assertTrue(customFunctionUrl.contains(mappedPath));
        assertEquals(mappedPath, customFunctionUrl);

        // Verify that the map method was called with the correct path (called during mock setup + actual execution)
        Mockito.verify(resourceResolver, times(2)).map("/adobe/forms/af/customfunctions/L2NvbnRlbnQvZm9ybXMvYWYvZGVtbw==");
    }

    @Test
    public void testGetAutoSaveProperties() throws Exception {
        context.load().json(BASE + "/test-content-auto-save.json", PATH_FORM_WITH_AUTO_SAVE);
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_AUTO_SAVE,
            FormContainer.class, context);
        assertNotNull(formContainer.getAutoSaveConfig());
        assertTrue(formContainer.getAutoSaveConfig().isEnableAutoSave());
        assertEquals(AutoSaveConfiguration.AutoSaveStrategyType.TIME, formContainer.getAutoSaveConfig().getAutoSaveStrategyType());
    }

    @Test
    public void testDefaultGetAutoSaveConfig() throws Exception {
        FormContainer formContainer1 = new FormContainer() {

            @Override
            public FormMetaData getMetaData() {
                return null;
            }

            @Override
            public String getEncodedCurrentPagePath() {
                return null;
            }

            @Override
            public String getThankYouMessage() {
                return null;
            }

            @Override
            public List<? extends ComponentExporter> getItems() {
                return null;
            }

            @Override
            public String getGridClassNames() {
                return null;
            }

            @Override
            public Map<String, String> getColumnClassNames() {
                return null;
            }

            @Override
            public int getColumnCount() {
                return 0;
            }

            @Override
            public AllowedComponentsExporter getExportedAllowedComponents() {
                return null;
            }
        };
        ;
        assertNull(formContainer1.getAutoSaveConfig());
    }

    private void setMockClientBuilderFactory(FormContainerImpl formContainer) {
        HttpClientBuilderFactory mockClientBuilderFactory = mock(HttpClientBuilderFactory.class);
        HttpClientBuilder mockHttpClientBuilder = mock(HttpClientBuilder.class);
        CloseableHttpClient mockHttpClient = mock(CloseableHttpClient.class);
        CloseableHttpResponse mockResponse = mock(CloseableHttpResponse.class);

        // Configure mock response with 200 status and spreadsheet in supported actions
        when(mockResponse.getStatusLine()).thenReturn(mock(StatusLine.class));
        when(mockResponse.getStatusLine().getStatusCode()).thenReturn(200);
        try {
            when(mockResponse.getEntity()).thenReturn(new StringEntity("{\"supported\":[\"spreadsheet\"]}"));

            // Wire up mock chain
            when(mockClientBuilderFactory.newBuilder()).thenReturn(mockHttpClientBuilder);
            when(mockHttpClientBuilder.build()).thenReturn(mockHttpClient);
            when(mockHttpClient.execute(any())).thenReturn(mockResponse);
        } catch (Exception e) {}

        // Register and inject mocks
        context.registerService(HttpClientBuilderFactory.class, mockClientBuilderFactory);
        Utils.setInternalState(formContainer, "clientBuilderFactory", mockClientBuilderFactory);
    }

    @Test
    void testConfiguredExclusionsCoverResourceAndEmbeddedExportsWithoutSubmissionMarker() throws Exception {
        context.registerInjectActivateService(new ModelExportExclusionPolicy(), "resourceTypes",
            new String[] { "core/fd/components/form/container/v2/container" }, "excludedProperties",
            new String[] { "/fd:submit/email/mailto" });
        context.registerInjectActivateService(new ModelExportExclusionPolicy(), "resourceTypes",
            new String[] { "core/fd/components/form/container/v2/container" }, "excludedProperties",
            new String[] { "/fd:submit/email/from" });
        context.resourceResolver().getResource(PATH_FORM_SUBMISSION_VIEW).adaptTo(ModifiableValueMap.class)
            .put("sling:resourceType", "core/fd/components/form/container/v2/container");
        Resource resource = context.currentResource(PATH_FORM_SUBMISSION_VIEW);
        FormContainer resourceModel = resource.adaptTo(FormContainer.class);
        Resource secondForm = context.resourceResolver().getResource(PATH_FORM_1);
        ModifiableValueMap secondFormProperties = secondForm.adaptTo(ModifiableValueMap.class);
        secondFormProperties.put("actionName", "email");
        secondFormProperties.put("mailto", new String[] { "second@example.com" });
        secondFormProperties.put("subject", "Second form");
        ObjectMapper mapper = new ObjectMapper();

        for (FormContainer model : new FormContainer[] { resourceModel, secondForm.adaptTo(FormContainer.class) }) {
            for (Class<? extends Views.Publish> view : Arrays.asList(Views.Publish.class, Views.Author.class)) {
                JsonNode exported = mapper.readTree(mapper.writerWithView(view).writeValueAsString(model));
                JsonNode email = exported.path("properties").path("fd:submit").path("email");
                assertFalse(email.has("mailto"));
                assertFalse(email.has("from"));
                assertTrue(email.has("subject"));
                Map<?, ?> rawEmail = (Map<?, ?>) ((Map<?, ?>) model.getProperties().get("fd:submit")).get("email");
                assertNotNull(rawEmail.get("mailto"));
            }
        }
        FormStructureParser parser = resource.adaptTo(FormStructureParser.class);
        assertNotNull(parser);
        JsonNode embedded = mapper.readTree(parser.getFormDefinition());
        assertFalse(embedded.path("properties").path("fd:submit").path("email").has("mailto"));
        assertTrue(embedded.path("properties").path("fd:submit").path("email").has("subject"));
        assertNotNull(resource.getValueMap().get("mailto"));
    }

    @Test
    void testSubmissionMarkersBypassExclusionsAcrossNestedExports() throws Exception {
        String containerType = "core/fd/components/form/container/v2/container";
        String panelType = "core/fd/components/form/panelcontainer/v1/panelcontainer";
        String fieldType = "core/fd/components/form/textinput/v1/textinput";
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { containerType, panelType, fieldType },
            "excludedProperties", new String[] { "/fd:submit/*/mailto", "/privateNote" });
        Resource resource = context.resourceResolver().getResource(PATH_FORM_SUBMISSION_VIEW);
        ModifiableValueMap formProperties = resource.adaptTo(ModifiableValueMap.class);
        formProperties.put("sling:resourceType", containerType);
        formProperties.put("privateNote", "form-private");
        String outer = PATH_FORM_SUBMISSION_VIEW + "/submission-outer";
        context.create().resource(outer, "sling:resourceType", panelType, "fieldType", "panel", "name", "outer",
            "privateNote", "outer-private");
        context.create().resource(outer + "/inner", "sling:resourceType", panelType, "fieldType", "panel", "name", "inner",
            "privateNote", "inner-private");
        context.create().resource(outer + "/inner/email", "sling:resourceType", fieldType, "fieldType", "text-input", "name", "email",
            "privateNote", "field-private");
        ObjectMapper mapper = new ObjectMapper();
        JsonNode recipients = mapper.valueToTree(formProperties.get("mailto"));
        Set<String> notes = new HashSet<>(Arrays.asList("form-private", "outer-private", "inner-private", "field-private"));
        String previous = System.getProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
        try {
            for (boolean attribute : new boolean[] { false, true }) {
                context.request().setHeader(FormConstants.X_ADOBE_FORM_DEFINITION,
                    attribute ? "" : FormConstants.FORM_DEFINITION_SUBMISSION);
                context.request().removeAttribute(FormConstants.X_ADOBE_FORM_DEFINITION);
                if (attribute) {
                    context.request().setAttribute(FormConstants.X_ADOBE_FORM_DEFINITION, FormConstants.FORM_DEFINITION_SUBMISSION);
                }
                for (boolean flatItems : new boolean[] { false, true }) {
                    System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, Boolean.toString(flatItems));
                    FormContainer requestModel = Utils.getComponentUnderTest(PATH_FORM_SUBMISSION_VIEW, FormContainerImpl.class, context);
                    for (Class<? extends Views.Publish> view : Arrays.asList(Views.Publish.class, Views.Author.class)) {
                        JsonNode exported = mapper.readTree(mapper.writerWithView(view).writeValueAsString(requestModel));
                        assertEquals(recipients, exported.path("properties").path("fd:submit").path("email").get("mailto"));
                        assertEquals(notes, new HashSet<>(exported.findValuesAsText("privateNote")));
                    }
                    FormStructureParser parser = context.request().adaptTo(FormStructureParser.class);
                    assertNotNull(parser);
                    JsonNode embedded = mapper.readTree(parser.getFormDefinition());
                    assertEquals(recipients, embedded.path("properties").path("fd:submit").path("email").get("mailto"));
                    assertEquals(notes, new HashSet<>(embedded.findValuesAsText("privateNote")));
                    FormContainer resourceModel = resource.adaptTo(FormContainer.class);
                    JsonNode siblings = mapper.readTree(mapper.writeValueAsString(Arrays.asList(requestModel, resourceModel)));
                    assertEquals(notes, new HashSet<>(siblings.get(0).findValuesAsText("privateNote")));
                    assertTrue(siblings.get(1).findValues("privateNote").isEmpty());
                    assertFalse(siblings.get(1).path("properties").path("fd:submit").path("email").has("mailto"));
                }
            }
        } finally {
            if (previous == null) {
                System.clearProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
            } else {
                System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, previous);
            }
        }
        assertEquals("form-private", resource.getValueMap().get("privateNote"));
        assertEquals(recipients, mapper.valueToTree(resource.getValueMap().get("mailto")));
    }

    @Test
    void testEdgeDeliveryEmbeddedExportBypassesConfiguredExclusions() throws Exception {
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { "core/fd/components/form/container/v2/container" },
            "excludedProperties", new String[] { "/privateNote" });
        Resource resource = context.resourceResolver().getResource(PATH_FORM_SUBMISSION_VIEW);
        ModifiableValueMap properties = resource.adaptTo(ModifiableValueMap.class);
        properties.put("sling:resourceType", "core/fd/components/form/container/v2/container");
        properties.put("privateNote", "submission-only");
        FormContainer requestModel = Utils.getComponentUnderTest(PATH_FORM_SUBMISSION_VIEW, FormContainerImpl.class, context);
        ObjectMapper mapper = new ObjectMapper();
        assertFalse(mapper.readTree(Utils.getJson(requestModel, Views.Publish.class)).path("properties").has("privateNote"));
        context.request().setAttribute("com.adobe.aem.wcm.franklin.internal.servlets.FranklinDeliveryServlet", Boolean.TRUE);
        FormStructureParser parser = context.request().adaptTo(FormStructureParser.class);
        assertNotNull(parser);
        JsonNode embedded = mapper.readTree(parser.getFormDefinition());
        assertEquals("submission-only", embedded.path("properties").path("privateNote").asText());
    }

    @Test
    void testDistinctFactoryPoliciesKeepComponentExclusionsIsolated() throws Exception {
        String panelType = "core/fd/components/form/panelcontainer/v1/panelcontainer";
        String proxyType = "test/components/scoped-panel";
        context.create().resource("/apps/" + proxyType, "sling:resourceSuperType", panelType);
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { "core/fd/components/form/container/v2/container" },
            "excludedProperties", new String[] { "/formNote" });
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { panelType },
            "excludedProperties", new String[] { "/panelNote" });
        Resource form = context.resourceResolver().getResource(PATH_FORM_1);
        form.adaptTo(ModifiableValueMap.class).put("formNote", "form-private");
        form.adaptTo(ModifiableValueMap.class).put("panelNote", "form-visible");
        String outer = PATH_FORM_1 + "/scoped-outer";
        context.create().resource(outer, "sling:resourceType", proxyType, "fieldType", "panel", "name", "outer",
            "formNote", "outer-visible", "panelNote", "outer-private");
        context.create().resource(outer + "/inner", "sling:resourceType", proxyType, "fieldType", "panel", "name", "inner",
            "formNote", "inner-visible", "panelNote", "inner-private");
        context.create().resource(outer + "/inner/email", "sling:resourceType",
            "core/fd/components/form/textinput/v1/textinput", "fieldType", "text-input", "name", "email",
            "formNote", "field-form-visible", "panelNote", "field-panel-visible");
        String previous = System.getProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
        try {
            for (boolean flatItems : new boolean[] { false, true }) {
                System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, Boolean.toString(flatItems));
                FormContainer model = Utils.getComponentUnderTest(PATH_FORM_1, FormContainerImpl.class, context);
                for (Class<? extends Views.Publish> view : Arrays.asList(Views.Publish.class, Views.Author.class)) {
                    JsonNode exported = new ObjectMapper().readTree(Utils.getJson(model, view));
                    assertEquals(new HashSet<>(Arrays.asList("outer-visible", "inner-visible", "field-form-visible")),
                        new HashSet<>(exported.findValuesAsText("formNote")));
                    assertEquals(new HashSet<>(Arrays.asList("form-visible", "field-panel-visible")),
                        new HashSet<>(exported.findValuesAsText("panelNote")));
                }
            }
        } finally {
            if (previous == null) {
                System.clearProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
            } else {
                System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, previous);
            }
        }
        assertEquals("form-private", form.getValueMap().get("formNote"));
        assertEquals("outer-private", context.resourceResolver().getResource(outer).getValueMap().get("panelNote"));
        assertEquals("inner-private", context.resourceResolver().getResource(outer + "/inner").getValueMap().get("panelNote"));
    }

    @Test
    void testProxyPanelExclusionsCoverNestedComponentsWithoutFilteringOtherTypes() throws Exception {
        String panelType = "core/fd/components/form/panelcontainer/v1/panelcontainer";
        String proxyType = "test/components/private-panel";
        context.create().resource("/apps/" + proxyType, "sling:resourceSuperType", panelType);
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { panelType },
            "excludedProperties", new String[] { "/privateNote" });
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { proxyType },
            "excludedProperties", new String[] { "/proxyNote" });
        String outer = PATH_FORM_1 + "/private-outer";
        context.create().resource(outer, "sling:resourceType", proxyType, "fieldType", "panel", "name", "outer",
            "privateNote", "outer-private", "proxyNote", "proxy-private");
        context.create().resource(outer + "/inner", "sling:resourceType", proxyType, "fieldType", "panel", "name", "inner",
            "privateNote", "inner-private", "proxyNote", "inner-proxy-private");
        context.create().resource(outer + "/inner/email", "sling:resourceType",
            "core/fd/components/form/textinput/v1/textinput", "fieldType", "text-input", "name", "email",
            "privateNote", "field-visible");
        assertNotNull(context.resourceResolver().getResource(outer + "/inner/email").adaptTo(ComponentExporter.class));
        String previous = System.getProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
        try {
            for (boolean flatItems : new boolean[] { false, true }) {
                System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, Boolean.toString(flatItems));
                FormContainer model = Utils.getComponentUnderTest(PATH_FORM_1, FormContainerImpl.class, context);
                JsonNode exported = new ObjectMapper().readTree(Utils.getJson(model, Views.Publish.class));
                assertEquals(Collections.singletonList("field-visible"), exported.findValuesAsText("privateNote"));
                assertTrue(exported.findValues("proxyNote").isEmpty());
            }
        } finally {
            if (previous == null) {
                System.clearProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP);
            } else {
                System.setProperty(FeatureToggleConstants.FT_SKIP_ITEMS_MAP, previous);
            }
        }
        assertEquals("outer-private", context.resourceResolver().getResource(outer).getValueMap().get("privateNote"));
    }

    @Test
    void testExportFiltersFinalPropertiesWithoutChangingServerProperties() throws Exception {
        context.registerInjectActivateService(new ModelExportExclusionPolicy(),
            "resourceTypes", new String[] { "core/fd/components/form/container/v2/container" },
            "excludedProperties", new String[] { "/fd:submit" });
        ModifiableValueMap resourceProperties = context.resourceResolver().getResource(PATH_FORM_SUBMISSION_VIEW)
            .adaptTo(ModifiableValueMap.class);
        resourceProperties.put("sling:resourceType", "core/fd/components/form/container/v2/container");
        resourceProperties.put("publicNote", "retained");
        FormConfigurationProvider configuration = mock(FormConfigurationProvider.class);
        context.registerAdapter(Resource.class, FormConfigurationProvider.class, configuration);
        context.currentResource(PATH_FORM_SUBMISSION_VIEW);
        FormContainer formContainer = context.currentResource().adaptTo(FormContainer.class);

        assertEquals(configuration, context.currentResource().adaptTo(FormConfigurationProvider.class));
        assertTrue(formContainer.getProperties().containsKey(ReservedProperties.FD_SUBMIT_PROPERTIES));
        JsonNode exported = new ObjectMapper().readTree(Utils.getJson(formContainer, Views.Publish.class));
        assertFalse(exported.get("properties").has(ReservedProperties.FD_SUBMIT_PROPERTIES));
        assertEquals("retained", exported.path("properties").path("publicNote").asText());
        assertTrue(formContainer.getProperties().containsKey(ReservedProperties.FD_SUBMIT_PROPERTIES));
    }

    @Test
    public void testJSONExportWithSubmissionAttribute() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_FORM_SUBMISSION_VIEW, FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        context.request().setAttribute(FormConstants.X_ADOBE_FORM_DEFINITION, FormConstants.FORM_DEFINITION_SUBMISSION);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        JsonNode submitJson = formJson.get("properties").get("fd:submit");
        assertTrue("Should have fd:submit at top level", submitJson != null);
        assertEquals("fd/af/components/guidesubmittype/franklin/spreadsheet", submitJson.get("actionType").asText());
        assertEquals("test@example.com", submitJson.get(SS_EMAIL).get("mailto").get(0).asText());
        assertEquals("sender@example.com", submitJson.get(SS_EMAIL).get("from").asText());
        assertEquals("Test Subject", submitJson.get(SS_EMAIL).get("subject").asText());
        assertEquals("spreadsheet", submitJson.get("actionName").asText());
        assertEquals("http://localhost/testurl", submitJson.get(SS_SPREADSHEET).get("spreadsheetUrl").asText());

        Utils.testJSONExport(formContainer,
            Utils.getTestExporterJSONPath(BASE, "withSubmissionAttribute"));
    }

    @Test
    public void testJSONExportWithSubmissionHeader() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_FORM_SUBMISSION_VIEW,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        context.request().setHeader(FormConstants.X_ADOBE_FORM_DEFINITION, FormConstants.FORM_DEFINITION_SUBMISSION);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        JsonNode submitJson = formJson.get("properties").get("fd:submit");
        assertTrue("Should have fd:submit at top level", submitJson != null);
        assertEquals("fd/af/components/guidesubmittype/franklin/spreadsheet", submitJson.get("actionType").asText());
        assertEquals("test@example.com", submitJson.get(SS_EMAIL).get("mailto").get(0).asText());
        assertEquals("sender@example.com", submitJson.get(SS_EMAIL).get("from").asText());
        assertEquals("Test Subject", submitJson.get(SS_EMAIL).get("subject").asText());
        assertEquals("spreadsheet", submitJson.get("actionName").asText());
        assertEquals("http://localhost/testurl", submitJson.get(SS_SPREADSHEET).get("spreadsheetUrl").asText());

        Utils.testJSONExport(formContainer,
            Utils.getTestExporterJSONPath(BASE, "withSubmissionAttribute"));
    }

    @Test
    public void testJSONExportWithoutSubmissionAttribute() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_FORM_SUBMISSION_VIEW,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        assertNull("Should not have fd:submit at top level", formJson.get("properties").get("fd:submit"));
        Utils.testJSONExport(formContainer,
            Utils.getTestExporterJSONPath(BASE, "withoutSubmissionAttribute"));
    }

    @Test
    public void testActionForUEFormSpreadsheetSubmission() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_UE_FORM_WITH_SPREADSHEET_SUBMISSION,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        assertEquals("action should be empty for ue form with submit action supported via submission service", "",
            formJson.get("action").asText());
        Utils.testJSONExport(formContainer,
            Utils.getTestExporterJSONPath(BASE, PATH_UE_FORM_WITH_SPREADSHEET_SUBMISSION));
    }

    @Test
    public void testActionForUEFormRestSubmission() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_UE_FORM_REST_SUBMISSION,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        assertTrue("action should not be empty for ue form with submit action not supported via submission service",
            formJson.get("action").asText().length() > 0);
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_UE_FORM_REST_SUBMISSION));
    }

    @Test
    public void testActionForCCFormSpreadsheetSubmission() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_CC_FORM_SPREADSHEET_SUBMISSION,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        String action = formJson.get("action").asText();
        String[] actionParts = action.split("/");
        String lastPart = actionParts[actionParts.length - 1];
        String decodedAction = new String(Base64.getDecoder().decode(lastPart));
        assertTrue(
            "action should end with .model.json for cc forms for submit action  supported via submission service",
            decodedAction.endsWith(".model.json"));
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_CC_FORM_SPREADSHEET_SUBMISSION));
    }

    @Test
    public void testActionForCCFormRestSubmission() throws Exception {
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_CC_FORM_REST_SUBMISSION,
            FormContainerImpl.class, context);
        setMockClientBuilderFactory(formContainer);
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writerWithView(Views.Publish.class).writeValueAsString(formContainer);
        JsonNode formJson = mapper.readTree(json);
        String action = formJson.get("action").asText();
        String[] actionParts = action.split("/");
        String lastPart = actionParts[actionParts.length - 1];
        String decodedAction = new String(Base64.getDecoder().decode(lastPart));
        assertTrue(
            "action should notend with .model.json for cc forms for submit action not supported via submission service",
            !decodedAction.endsWith(".model.json"));
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_CC_FORM_REST_SUBMISSION));
    }

    @Test
    void testExcludeFromDoRIfHiddenFromViewPrint() throws Exception {
        // Setup: create a resource structure with fd:view/print child and excludeFromDoRIfHidden property
        context.create().resource(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN,
            "sling:resourceType", "core/fd/components/form/container/v2/container");
        context.create().resource(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN + "/fd:view/print",
            "excludeFromDoRIfHidden", true);

        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN, FormContainer.class, context);
        Map<String, Object> dorProperties = ((FormContainerImpl) formContainer).getDorProperties();
        assertTrue(dorProperties.containsKey("fd:excludeFromDoRIfHidden"));
        assertEquals(true, dorProperties.get("fd:excludeFromDoRIfHidden"));
    }

    @Test
    void testExcludeFromDoRIfHiddenFromViewPrintFalse() throws Exception {
        // Setup: create a resource structure with fd:view/print child and excludeFromDoRIfHidden property set to false
        context.create().resource(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN,
            "sling:resourceType", "core/fd/components/form/container/v2/container");
        context.create().resource(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN + "/fd:view/print",
            "excludeFromDoRIfHidden", false);

        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_EXCLUDE_FROM_DOR_IF_HIDDEN, FormContainer.class, context);
        Map<String, Object> dorProperties = ((FormContainerImpl) formContainer).getDorProperties();
        assertTrue(dorProperties.containsKey("fd:excludeFromDoRIfHidden"));
        assertEquals(false, dorProperties.get("fd:excludeFromDoRIfHidden"));
    }

    @Test
    void testJSONExportWithFragment() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_FRAGMENT, FormContainerImpl.class, context);
        Utils.testJSONExport(formContainer, Utils.getTestExporterJSONPath(BASE, PATH_FORM_WITH_FRAGMENT));
    }

    @Test
    void testSetLang() throws Exception {
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_1, FormContainer.class, context);
        // Test setting a language
        String testLang = "fr";
        formContainer.setLang(testLang);
        // Verify that the language was set correctly
        assertEquals(testLang, formContainer.getLang());
        // Test setting another language
        String anotherLang = "es";
        formContainer.setLang(anotherLang);
        assertEquals(anotherLang, formContainer.getLang());
        // Test setting null language
        formContainer.setLang(null);
        assertEquals(formContainer.getLang(), "en");
    }

    // ─── SSV submit-properties tests ──────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @Test
    void testSsvPropertiesNotExposedInFormJson() throws Exception {
        // SSV config (enableServerSideValidation, ssvCloudServicePath) must never appear in
        // the exported form JSON. The submit servlet reads them directly from JCR. Exposing
        // ssvCloudServicePath to clients leaks an internal JCR path.
        context.request().setAttribute(FormConstants.X_ADOBE_FORM_DEFINITION, FormConstants.FORM_DEFINITION_SUBMISSION);
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_SSV, FormContainerImpl.class, context);

        Map<String, Object> props = formContainer.getProperties();
        assertNotNull("fd:submit must be present in submission view", props.get(ReservedProperties.FD_SUBMIT_PROPERTIES));

        Map<String, Object> submit = (Map<String, Object>) props.get(ReservedProperties.FD_SUBMIT_PROPERTIES);
        assertNull("serverSideValidation block must NOT be in the form JSON to avoid leaking JCR paths",
            submit.get("serverSideValidation"));
        assertFalse("enableServerSideValidation must not be a top-level submit property",
            submit.containsKey(ReservedProperties.PN_ENABLE_SERVER_SIDE_VALIDATION));
        assertFalse("ssvCloudServicePath must not be a top-level submit property",
            submit.containsKey(ReservedProperties.PN_SSV_CLOUD_SERVICE_PATH));
    }

    @SuppressWarnings("unchecked")
    @Test
    void testSubmitPropertiesHasNoSsvBlockWhenDisabled() throws Exception {
        context.request().setAttribute(FormConstants.X_ADOBE_FORM_DEFINITION, FormConstants.FORM_DEFINITION_SUBMISSION);
        FormContainerImpl formContainer = Utils.getComponentUnderTest(PATH_FORM_SSV_DISABLED, FormContainerImpl.class, context);

        Map<String, Object> props = formContainer.getProperties();
        assertNotNull("fd:submit must be present in submission view", props.get(ReservedProperties.FD_SUBMIT_PROPERTIES));

        Map<String, Object> submit = (Map<String, Object>) props.get(ReservedProperties.FD_SUBMIT_PROPERTIES);
        assertNull("serverSideValidation block must be absent when SSV is not configured", submit.get("serverSideValidation"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void testSubmitPropertiesAbsentWithoutSubmissionViewHeader() throws Exception {
        // Without the submission view request attribute, fd:submit must not be exported
        FormContainer formContainer = Utils.getComponentUnderTest(PATH_FORM_WITH_SSV, FormContainer.class, context);

        Map<String, Object> props = formContainer.getProperties();
        assertNull("fd:submit must NOT be present in regular (non-submission-view) rendering",
            props.get(ReservedProperties.FD_SUBMIT_PROPERTIES));
    }
}
