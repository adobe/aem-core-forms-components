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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.lang3.StringUtils;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.caconfig.resource.ConfigurationResourceResolver;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.adobe.granite.crypto.CryptoException;
import com.adobe.granite.crypto.CryptoSupport;

/**
 * Registry of configured {@link FieldVerifier}s (the "which verifier can attest which attribute" table).
 * <p>
 * Verifiers come from the form's cloud configuration ({@code settings/cloudconfigs/fd-verification/<name>}, selected
 * by {@code fd:verificationConfig} on the form container) or, as a fallback, from OSGi factory configurations.
 */
@Component(service = VerifierRegistry.class, immediate = true)
public class VerifierRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(VerifierRegistry.class);

    private final Map<String, FieldVerifier> verifiers = new ConcurrentHashMap<>();
    /** Cloud-config verifiers keyed by config path; rebuilt when the config changes. */
    private final Map<String, CachedVerifier> cloudVerifiers = new ConcurrentHashMap<>();

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policyOption = ReferencePolicyOption.GREEDY)
    private volatile ConfigurationResourceResolver configResolver;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policyOption = ReferencePolicyOption.GREEDY)
    private volatile CryptoSupport cryptoSupport;

    private static final class CachedVerifier {
        final String stamp;
        final FieldVerifier verifier;

        CachedVerifier(String stamp, FieldVerifier verifier) {
            this.stamp = stamp;
            this.verifier = verifier;
        }
    }

    void setConfigResolver(ConfigurationResourceResolver configResolver) {
        this.configResolver = configResolver;
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC, service = FieldVerifier.class)
    protected void bindVerifier(FieldVerifier verifier) {
        verifiers.put(verifier.getId(), verifier);
    }

    protected void unbindVerifier(FieldVerifier verifier) {
        verifiers.remove(verifier.getId(), verifier);
    }

    /**
     * @param id
     *            verifier id
     * @return verifier or null
     */
    @Nullable
    public FieldVerifier get(@Nullable String id) {
        return id == null ? null : verifiers.get(id);
    }

    /**
     * Resolves a verifier for a form: the form's cloud configuration first, then OSGi configurations.
     *
     * @param context
     *            any resource of the form (used for context-aware configuration lookup)
     * @param id
     *            verifier id / cloud configuration name
     * @return verifier or null
     */
    @Nullable
    public FieldVerifier get(@Nullable Resource context, @Nullable String id) {
        if (id == null) {
            return null;
        }
        FieldVerifier cloud = context == null ? null : fromCloudConfig(context, id);
        return cloud != null ? cloud : verifiers.get(id);
    }

    /**
     * AEM Forms points {@code sling:configRef} of a form at its own {@code /conf/forms/...} folder, so the configuration
     * container chosen in the form properties ({@code cq:conf}) is not part of context-aware resolution. Returns that
     * container so configurations stored there are found too.
     */
    @Nullable
    static String formConfContainer(@Nullable Resource context) {
        for (Resource r = context; r != null; r = r.getParent()) {
            String conf = r.getValueMap().get("cq:conf", String.class);
            if (StringUtils.isBlank(conf)) {
                Resource content = r.getChild("jcr:content");
                conf = content == null ? null : content.getValueMap().get("cq:conf", String.class);
            }
            if (StringUtils.startsWith(conf, "/conf/")) {
                return StringUtils.removeEnd(conf, "/");
            }
        }
        return null;
    }

    @Nullable
    private FieldVerifier fromCloudConfig(@NotNull Resource context, @NotNull String id) {
        ConfigurationResourceResolver resolver = configResolver;
        if (resolver == null || !id.matches("[\\w-]{1,100}")) {
            return null;
        }
        Resource config = resolver.getResource(context, VerificationConstants.CLOUDCONFIG_BUCKET,
            VerificationConstants.CLOUDCONFIG_PREFIX + id);
        if (config == null) {
            String conf = formConfContainer(context);
            config = conf == null ? null
                : context.getResourceResolver().getResource(conf + "/" + VerificationConstants.CLOUDCONFIG_BUCKET + "/"
                    + VerificationConstants.CLOUDCONFIG_PREFIX + id);
        }
        Resource content = config == null ? null : config.getChild("jcr:content");
        if (content == null) {
            return null;
        }
        ValueMap vm = content.getValueMap();
        String stamp = String.valueOf(vm.get("jcr:lastModified", vm.get("cq:lastModified", "")));
        CachedVerifier cached = cloudVerifiers.get(content.getPath());
        if (cached != null && cached.stamp.equals(stamp)) {
            return cached.verifier;
        }
        Map<String, Object> props = new LinkedHashMap<>(vm);
        // Configurations created in Tools > Cloud Services may only have a title.
        if (StringUtils.isBlank(vm.get("displayName", String.class)) && vm.containsKey("jcr:title")) {
            props.put("displayName", vm.get("jcr:title", String.class));
        }
        if (OpenId4VpFieldVerifier.TYPE.equals(vm.get("type", String.class))) {
            String missing = OpenId4VpFieldVerifier.missingConfig(props);
            if (missing != null) {
                LOG.warn("OpenID4VP verifier configuration {} is missing {}", content.getPath(), missing);
                return null;
            }
            FieldVerifier v = OpenId4VpFieldVerifier.fromProperties(id, props);
            cloudVerifiers.put(content.getPath(), new CachedVerifier(stamp, v));
            return v;
        }
        props.put("clientSecret", unprotect(vm.get("clientSecret", "")));
        if (StringUtils.isAnyBlank(vm.get("issuer", String.class), vm.get("baseUrl", String.class),
            vm.get("audience", String.class))) {
            LOG.warn("Verifier cloud configuration {} is incomplete", content.getPath());
            return null;
        }
        FieldVerifier v = HttpFieldVerifier.fromProperties(id, props);
        cloudVerifiers.put(content.getPath(), new CachedVerifier(stamp, v));
        return v;
    }

    private String unprotect(String secret) {
        CryptoSupport crypto = cryptoSupport;
        if (crypto != null && crypto.isProtected(secret)) {
            try {
                return crypto.unprotect(secret);
            } catch (CryptoException e) {
                LOG.warn("Could not decrypt verifier client secret");
                return "";
            }
        }
        return secret;
    }

    /**
     * Authoring check: is there a configured verifier for this attribute?
     *
     * @param rule
     *            rule
     * @return null when ok, otherwise a problem description
     */
    @Nullable
    public String problemWith(@Nullable Resource context, @NotNull FieldVerificationRule rule) {
        FieldVerifier v = get(context, rule.getVerifierId());
        if (v == null) {
            return "No verifier configured with id '" + rule.getVerifierId() + "'";
        }
        if (!v.getClaims().contains(rule.getClaim())) {
            return "Verifier '" + v.getId() + "' cannot attest claim '" + rule.getClaim() + "'";
        }
        String subject = subjectFor(v, rule);
        if (!v.getSubjects().isEmpty() && !v.getSubjects().contains(subject)) {
            return "Verifier '" + v.getId() + "' does not support subject '" + subject + "'";
        }
        return null;
    }

    /** A field without an explicit subject uses the verifier's only subject, if it has exactly one. */
    @NotNull
    static String subjectFor(@NotNull FieldVerifier v, @NotNull FieldVerificationRule rule) {
        if (!rule.isSubjectSet() && v.getSubjects().size() == 1) {
            return v.getSubjects().get(0);
        }
        return rule.getSubject();
    }

    @NotNull
    String subjectFor(@Nullable Resource context, @NotNull FieldVerificationRule rule) {
        FieldVerifier v = get(context, rule.getVerifierId());
        return v == null ? rule.getSubject() : subjectFor(v, rule);
    }

    /**
     * @param form
     *            form container
     * @return public description of the verifiers this form uses (no secrets)
     */
    @NotNull
    public List<Map<String, Object>> describe(@NotNull Resource form) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, FieldVerifier> used = new LinkedHashMap<>();
        for (FieldVerificationRule r : FieldVerificationRule.collect(form)) {
            FieldVerifier fv = get(form, r.getVerifierId());
            if (fv != null) {
                used.putIfAbsent(fv.getId(), fv);
            }
        }
        for (FieldVerifier v : used.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", v.getId());
            m.put("name", v.getDisplayName());
            m.put("issuer", v.getIssuer());
            m.put("claims", v.getClaims());
            m.put("subjects", v.getSubjects());
            out.add(m);
        }
        return out;
    }
}
