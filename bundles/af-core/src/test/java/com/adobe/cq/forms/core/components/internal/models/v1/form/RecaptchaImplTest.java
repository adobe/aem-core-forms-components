/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2023 Adobe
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

import java.util.Map;

import javax.json.Json;
import javax.json.JsonObject;
import javax.json.JsonReader;

import org.apache.sling.api.resource.ModifiableValueMap;
import org.apache.sling.api.resource.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;

import com.adobe.aemds.guide.model.HCaptchaConfiguration;
import com.adobe.aemds.guide.model.ReCaptchaConfigurationModel;
import com.adobe.aemds.guide.model.TurnstileConfiguration;
import com.adobe.aemds.guide.service.CloudConfigurationProvider;
import com.adobe.aemds.guide.service.GuideException;
import com.adobe.cq.forms.core.Utils;
import com.adobe.cq.forms.core.components.internal.form.FormConstants;
import com.adobe.cq.forms.core.components.models.form.Captcha;
import com.adobe.cq.forms.core.components.models.form.FieldType;
import com.adobe.cq.forms.core.components.views.Views;
import com.adobe.cq.forms.core.context.FormsCoreComponentTestContext;
import io.wcm.testing.mock.aem.junit5.AemContext;
import io.wcm.testing.mock.aem.junit5.AemContextExtension;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(AemContextExtension.class)
public class RecaptchaImplTest {
    private static final String BASE = "/form/recaptcha";
    private static final String CONTENT_ROOT = "/content";
    private static final String PATH_RECAPTCHA = CONTENT_ROOT + "/recaptcha";
    private static final String PATH_RECAPTCHA_WITHOUT_FEILDTYPE = CONTENT_ROOT + "/recaptcha-without-fieldtype";

    private final AemContext context = FormsCoreComponentTestContext.newAemContext();

    ReCaptchaConfigurationModel reCaptchaConfiguration = Mockito.mock(ReCaptchaConfigurationModel.class);

    CloudConfigurationProvider cloudConfigurationProvider = new CloudConfigurationProvider() {
        @Override
        public ReCaptchaConfigurationModel getRecaptchaCloudConfiguration(Resource resource) throws GuideException {
            return reCaptchaConfiguration;
        }

        @Override
        public String getCustomFunctionUrl(Resource resource) {
            return null;
        }

        @Override
        public String getCustomFunctionFranklinProxyUrl(Resource resource) {
            return null;
        }

        @Override
        public HCaptchaConfiguration getHCaptchaCloudConfiguration(Resource resource) throws GuideException {
            return null;
        }

        @Override
        public TurnstileConfiguration getTurnstileCloudConfiguration(Resource resource) throws GuideException {
            return null;
        }
    };

    @BeforeEach
    void setUp() throws GuideException {
        context.load().json(BASE + FormsCoreComponentTestContext.TEST_CONTENT_JSON, CONTENT_ROOT);
        context.registerService(CloudConfigurationProvider.class, cloudConfigurationProvider);
    }

    @Test
    void testExportedType() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(FormConstants.RT_FD_FORM_RECAPTCHA_V1, recaptcha.getExportedType());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.getExportedType()).thenCallRealMethod();
        assertEquals("", recaptchaMock.getExportedType());
    }

    @Test
    void testFieldType() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(FieldType.CAPTCHA.getValue(), recaptcha.getFieldType());
    }

    @Test
    void testGetName() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals("test-recaptcha", recaptcha.getName());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.getName()).thenCallRealMethod();
        assertEquals(null, recaptchaMock.getName());
    }

    @Test
    void testGetRecaptchaProvider() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals("recaptcha", recaptcha.getProvider());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.getName()).thenCallRealMethod();
        assertEquals(null, recaptchaMock.getName());
    }

    @Test
    void testGetConfigurationPath() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals("v2checkbox", recaptcha.getCloudServicePath());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.getName()).thenCallRealMethod();
        assertEquals(null, recaptchaMock.getName());
    }

    @Test
    void testIsVisible() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(true, recaptcha.isVisible());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.isVisible()).thenCallRealMethod();
        assertEquals(null, recaptchaMock.isVisible());
    }

    @Test
    void testIsEnabled() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(true, recaptcha.isEnabled());
        Captcha recaptchaMock = Mockito.mock(Captcha.class);
        when(recaptchaMock.isEnabled()).thenCallRealMethod();
        assertEquals(null, recaptchaMock.isEnabled());
    }

    @Test
    void testIsRequired() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(Boolean.TRUE, recaptcha.isRequired());
    }

    @Test
    void testIsRequiredWithoutFieldType() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA_WITHOUT_FEILDTYPE, Captcha.class, context);
        assertEquals(Boolean.TRUE, recaptcha.isRequired());
    }

    @Test
    void testJSONExport() throws Exception {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        Utils.testJSONExport(recaptcha, Utils.getTestExporterJSONPath(BASE, PATH_RECAPTCHA));
    }

    @Test
    void getEnterpriseUrl() {
        when(reCaptchaConfiguration.version()).thenReturn("enterprise");
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        Map<String, Object> captchaProps = recaptcha.getCaptchaProperties();
        String enterpriseUrl = (String) captchaProps.get("uri");
        assertEquals("https://www.recaptcha.net/recaptcha/enterprise.js", enterpriseUrl);
    }

    @Test
    void getV3Url() {
        // reCAPTCHA v3 uses the classic (non-enterprise) endpoint, same as v2.
        when(reCaptchaConfiguration.version()).thenReturn("v3");
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        Map<String, Object> captchaProps = recaptcha.getCaptchaProperties();
        assertEquals("https://www.recaptcha.net/recaptcha/api.js", captchaProps.get("uri"));
        assertEquals("v3", captchaProps.get("version"));
    }

    @Test
    void getCaptchaDisplayModeForV3() {
        // v3 has no visible challenge, so it must report as invisible for auto token fetch on submit.
        when(reCaptchaConfiguration.version()).thenReturn("v3");
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals("invisible", recaptcha.getCaptchaDisplayMode());
    }

    @Test
    void getCaptchaDisplayModeForNonV3() {
        when(reCaptchaConfiguration.version()).thenReturn("enterprise");
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals("visible", recaptcha.getCaptchaDisplayMode());
    }

    @ParameterizedTest
    @CsvSource({
        "v2, normal, visible",
        "v2, compact, visible",
        "v2, invisible, invisible",
        "v2, , visible",
        "v3, normal, invisible",
        "v3, compact, invisible",
        "v3, invisible, invisible",
        "v3, , invisible",
        "enterprise, normal, visible",
        "enterprise, compact, visible",
        "enterprise, invisible, visible",
        "enterprise, , visible",
        ", normal, visible",
        ", compact, visible",
        ", invisible, visible",
        ", , visible"
    })
    void testDisplayModeForVersionAndSizeCombinations(String version, String size, String expectedMode) {
        when(reCaptchaConfiguration.version()).thenReturn(version);
        ModifiableValueMap properties = context.resourceResolver().getResource(PATH_RECAPTCHA).adaptTo(ModifiableValueMap.class);
        if (size == null) {
            properties.remove("recaptchaSize");
        } else {
            properties.put("recaptchaSize", size);
        }
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);
        assertEquals(expectedMode, recaptcha.getCaptchaDisplayMode());
        assertEquals(Boolean.TRUE, recaptcha.isRequired());
    }

    @Test
    void testV2InvisibleJSONExport() {
        when(reCaptchaConfiguration.version()).thenReturn("v2");
        when(reCaptchaConfiguration.siteKey()).thenReturn("test-site-key");
        when(reCaptchaConfiguration.keyType()).thenReturn("checkbox");
        context.resourceResolver().getResource(PATH_RECAPTCHA).adaptTo(ModifiableValueMap.class).put("recaptchaSize", "invisible");
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA, Captcha.class, context);

        try (JsonReader reader = Json.createReader(Utils.getJson(recaptcha, Views.Publish.class))) {
            JsonObject exported = reader.readObject();
            JsonObject captcha = exported.getJsonObject("properties").getJsonObject("fd:captcha");
            assertEquals("invisible", exported.getString("captchaDisplayMode"));
            assertEquals("captcha", exported.getString("fieldType"));
            assertEquals(true, exported.getBoolean("visible"));
            assertEquals("recaptcha", captcha.getString("provider"));
            assertEquals(Json.createObjectBuilder()
                .add("siteKey", "test-site-key")
                .add("uri", "https://www.recaptcha.net/recaptcha/api.js")
                .add("size", "invisible")
                .add("theme", "light")
                .add("type", "image")
                .add("version", "v2")
                .add("keyType", "checkbox")
                .build(), captcha.getJsonObject("config"));
        }
        assertEquals(Boolean.TRUE, recaptcha.isRequired());
    }

    @Test
    void testNoFieldType() {
        Captcha recaptcha = Utils.getComponentUnderTest(PATH_RECAPTCHA_WITHOUT_FEILDTYPE, Captcha.class, context);
        assertEquals(FieldType.CAPTCHA.getValue(), recaptcha.getFieldType());
    }
}
