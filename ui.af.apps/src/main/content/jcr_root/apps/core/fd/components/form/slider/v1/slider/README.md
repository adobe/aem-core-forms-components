<!--
Copyright 2026 Adobe

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
-->
Adaptive Form Slider (v1)
====
Adaptive Form Slider field component written in HTL. Lets users pick a numeric value within a range.

## Features

* Native HTML5 `<input type="range">`, operable by mouse, touch and keyboard
* Optional number input next to the slider (`./fd:showInput`, off by default), kept in sync with the slider in both directions
* Without the number input, the value bubble stays visible above the thumb
* Configurable minimum, maximum, step and default value
* Exports `fieldType: "range"` and `type: "number"`, so the value works in rules and calculations
* Custom constraint messages (minimum, maximum, step)
* Styles

### Use Object
The Form Slider component uses the `com.adobe.cq.forms.core.components.models.form.Slider` Sling Model for its Use-object.

### Edit Dialog Properties
The following properties are written to JCR for this component and are expected to be available as `Resource` properties:

1. `./jcr:title` - defines the label to use for this field
2. `./hideTitle` - if set to `true`, the label of this field will be hidden
3. `./name` - defines the name of the field, which will be submitted with the form data
4. `./default` - defines the initial value of the field
5. `./minimum` - lowest value; must be less than `./maximum`
6. `./maximum` - highest value
7. `./fd:step` - granularity of the slider; must be greater than 0. Values are counted from `./minimum`. It is stored with the `fd:` prefix but exported as the top-level `step` key, which is what the form runtime validates against
8. `./description` - defines a help message that can be rendered in the field as a hint for the user
9. `./required` - if set to `true`, the field is marked as required
10. `./minimumMessage`, `./maximumMessage`, `./stepMessage` - constraint violation messages
11. `./fieldType` - always `range`
12. `./type` - always `number`
13. `./fd:showInput` - renders a number input next to the slider; only when set to `true` (off by default). When off, the value bubble stays visible above the thumb

### Exported Model
* `step`, `minimum` and `maximum` are exported as top-level constraint keys.
* `fd:showInput` is exported under `properties` as a boolean, so headless renderers can read it too.

### BEM Description
The tree follows the HTML structure:
```
BLOCK cmp-adaptiveform-slider
    ELEMENT cmp-adaptiveform-slider__label-container
        ELEMENT cmp-adaptiveform-slider__label
        ELEMENT cmp-adaptiveform-slider__questionmark
    ELEMENT cmp-adaptiveform-slider__widget-container
        ELEMENT cmp-adaptiveform-slider__track
            ELEMENT cmp-adaptiveform-slider__widget
            ELEMENT cmp-adaptiveform-slider__tooltip
            ELEMENT cmp-adaptiveform-slider__min
            ELEMENT cmp-adaptiveform-slider__max
        ELEMENT cmp-adaptiveform-slider__input
    ELEMENT cmp-adaptiveform-slider__shortdescription
    ELEMENT cmp-adaptiveform-slider__longdescription
    ELEMENT cmp-adaptiveform-slider__errormessage
    MODIFIER cmp-adaptiveform-slider--value-always
    MODIFIER cmp-adaptiveform-slider--filled
    MODIFIER cmp-adaptiveform-slider--empty
```

* `cmp-adaptiveform-slider__track` wraps the range input and the tooltip, and is the positioning context for the tooltip.
* `cmp-adaptiveform-slider__tooltip` is a bubble above the thumb that shows the current value. It appears on hover, focus and drag, and is hidden when the slider is disabled. Its horizontal position comes from the `--cmp-slider-pct` CSS variable (0 to 1), set by the view script.
* `cmp-adaptiveform-slider__track--enhanced` enables the drawn track: fill and tick dots come from the `--cmp-slider-pct` and `--cmp-slider-ticks` CSS variables. They are derived from the exported minimum, maximum, step and value and set only by the view script at runtime, so nothing is computed on the server and the authoring editor shows a plain track.
* `cmp-adaptiveform-slider__track--ticks` is added by the view script when the range has between 1 and 20 steps. It draws one tick per step through the `--cmp-slider-ticks` CSS variable; for more steps no ticks are shown, which keeps small screens readable.
* `cmp-adaptiveform-slider__min` and `cmp-adaptiveform-slider__max` are `<span>` elements inside the track that show the range bounds under the left and right ends of the track. They are `aria-hidden` because the range input already exposes `aria-valuemin` and `aria-valuemax`.
* `cmp-adaptiveform-slider__input` is the number input next to the track, rendered only when `./fd:showInput` is `true`. Dragging the slider updates it live; typing a number moves the slider, and the value is normalized to the range and step and written to the model on blur or Enter.
* `cmp-adaptiveform-slider--value-always` is rendered unless `./fd:showInput` is `true`. It keeps the tooltip bubble permanently visible so the value stays readable without the number input.
* `cmp-adaptiveform-slider--filled` and `cmp-adaptiveform-slider--empty` are added at runtime by the shared form field view, depending on whether the field has a value.

### JavaScript Data Attribute Bindings
Required for initialization of the component in the form view:
1. `data-cmp-is="adaptiveFormSlider"`
2. `data-cmp-adaptiveformcontainer-path="${formstructparser.formContainerPath}"`

Optional, reflecting the current state of the field:
1. `data-cmp-valid` - whether the field is currently valid (drives the valid and invalid styling)
2. `data-cmp-required` - whether the field is required
3. `data-cmp-enabled` - whether the field is enabled
4. `data-cmp-readonly` - whether the field is read-only
5. `data-cmp-visible` - whether the field is visible
