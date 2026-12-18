# Configurable model export exclusions

Adaptive Forms Core Components can exclude selected configuration from the
`properties` map in their exported JSON. Configuration is customer-managed and
opt-in: no exclusion policies are installed by default.

## Configuration

Create a factory configuration for
`com.adobe.cq.forms.core.components.internal.form.ModelExportExclusionPolicy`.
For example, deploy this file in your application's `osgiconfig/config.publish`
folder:

```text
com.adobe.cq.forms.core.components.internal.form.ModelExportExclusionPolicy~submission.cfg.json
```

```json
{
  "resourceTypes": [
    "core/fd/components/form/container/v2/container"
  ],
  "excludedProperties": [
    "/fd:submit/email/mailto",
    "/fd:submit/email/cc",
    "/fd:submit/email/bcc"
  ]
}
```

This example removes the selected email recipient properties when they are
present in the model. It is not a universal safe exclusion list: validate the
properties your renderers, integrations, and submission clients actually need.

`resourceTypes` matches using Sling resource-type inheritance. A rule for a Core
Component also applies to customer proxies descending from it. A rule for a
customer proxy applies only to that proxy and its descendants. One configuration
therefore applies across multiple forms without referencing their content paths.
All matching factory configurations apply; a narrower rule cannot re-enable an
excluded property.

Different component types can have different exclusions. Each factory instance
pairs its own `resourceTypes` with its own `excludedProperties`; the lists are not
combined across instances. For example, alongside the form-container policy
above, deploy
`com.adobe.cq.forms.core.components.internal.form.ModelExportExclusionPolicy~panels.cfg.json`:

```json
{
  "resourceTypes": [
    "core/fd/components/form/panelcontainer/v1/panelcontainer"
  ],
  "excludedProperties": [
    "/panelNote"
  ]
}
```

The form-container policy removes the configured email recipients only from
matching form containers. This second policy removes `panelNote` only from
matching panels, including panels nested inside other panels. A `panelNote` on
the form container or an unrelated field is unaffected by the panel policy.

`excludedProperties` contains JSON Pointer paths relative to the component's
`properties` map, not the whole model, with a `*` extension for matching any
single map-key segment. For example:

| Pointer | Effect |
| --- | --- |
| `/internalNote` | Removes the direct `internalNote` property. |
| `/fd:submit/email/mailto` | Removes only the nested recipient property, including an array of recipients. |
| `/fd:submit/*` | Removes all immediate children of `fd:submit`, retaining the parent as an empty object. |
| `/fd:submit/*/mailto` | Removes `mailto` from each immediate child map of `fd:submit`, leaving other keys unchanged. |
| `/custom/a~1b` | Removes the key `a/b` inside `custom`; `~1` escapes `/` and `~0` escapes `~`. |

Both settings require at least one entry. A wildcard occupies a complete segment;
partial patterns such as `mail*`, recursive `**` patterns, and malformed pointers
are rejected. Multiple wildcard segments are supported, but each matches only
one level. Resource types still use Sling inheritance, not wildcard matching.
Missing properties and non-map branches are left unchanged. Array elements are
not traversed: remove the array-valued property as a whole. A terminal wildcard
removes all matching map entries, including entries whose values are arrays,
scalars, or null, without changing stored data.
Invalid updates log an error and retain the last valid active policy. An invalid
initial configuration fails activation and does not provide an active policy;
check configuration/component status before considering the policy deployed.

## Serialization and compatibility

The existing internal `FormConfigurationProviderImpl` resolves the configured
policies for each resource. A serializer on the Core model's `properties` getter
applies them after the complete getter, including subclass additions, has run. Nested panels,
fields, and fragments resolve the policy for their own component resource.
Both the `items` array and `:items` map representations are supported.

Filtering affects ordinary Jackson serialization, including the Sling model
export and the embedded definition produced by `FormStructureParserImpl`,
regardless of Jackson view. Deploying the policy only on publish does not change
author configuration.

Submission-marked exports bypass these configurable exclusions to preserve the
existing submission contract. The existing
`ComponentUtils.shouldIncludeSubmitProperties(request)` identifies requests whose
`x-adobe-form-definition` header or attribute equals `submission`. The decision
also applies to nested, resource-adapted components within that export.
`FormStructureParserImpl` propagates the marker to its serializer, including when
its existing Edge Delivery detection selects the submission view. Consequently,
EDS-rendered embedded definitions can retain configured properties as well.
Resource-only exports without a submission context remain filtered.

The submission header can be supplied by an HTTP client. This bypass is a
compatibility mechanism, not a way to distinguish a trusted backend from a public
caller or to make the configured properties inaccessible to clients.

Direct server-side calls to `getProperties()` and stored JCR configuration remain
unchanged. Filtering copies the affected maps instead of modifying model state.
This preserves configuration for consumers that use those direct getters or
JCR, but does not guarantee compatibility with consumers that read serialized
definitions. Test email, REST, workflow, FDM, custom submit actions, and any
headless integrations affected by the selected exclusions before enabling them.

The mechanism applies to Core models derived from `AbstractFormComponentImpl`.
The public `FormConfigurationProvider` interface and its exported package version
are unchanged. The serializer uses the internal implementation adapter, so replacing
the public provider adapter does not bypass configured exclusions in ordinary exports.
Independently implemented APIs, serializers, and custom models that do
not use the Core serialization path need their own integration; serializing the
raw properties map directly does not invoke the component's serializer.

This is not a filter for arbitrary model getters, raw JCR representations, or
submitted business data. Property exclusion is not authorization and does not
replace endpoint access control, submission validation, or abuse prevention.

## Rollout

1. Validate the selected properties in a non-production environment, checking
   both anonymous model responses and embedded HTML definitions.
2. Verify affected forms still render and submit correctly and confirm that
   required internal consumers retain their configuration.
3. Deploy the policy and invalidate affected Dispatcher/CDN caches, including
   cached form pages with embedded definitions. Existing cached responses and
   already-created Sling Model instances are not retroactively filtered.
4. To roll back, restore or remove the factory configuration and invalidate the
   same caches.
