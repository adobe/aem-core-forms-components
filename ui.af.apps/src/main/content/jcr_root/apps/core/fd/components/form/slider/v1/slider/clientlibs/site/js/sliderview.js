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
(function() {

    "use strict";
    class Slider extends FormView.FormFieldBase {

        static NS = FormView.Constants.NS;
        static IS = "adaptiveFormSlider";
        static bemBlock = 'cmp-adaptiveform-slider';
        static MAX_TICKS = 20;
        static selectors  = {
            self: "[data-" + this.NS + '-is="' + this.IS + '"]',
            widget: `.${Slider.bemBlock}__widget`,
            label: `.${Slider.bemBlock}__label`,
            description: `.${Slider.bemBlock}__longdescription`,
            errorDiv: `.${Slider.bemBlock}__errormessage`,
            qm: `.${Slider.bemBlock}__questionmark`,
            tooltipDiv: `.${Slider.bemBlock}__shortdescription`,
            valueTooltip: `.${Slider.bemBlock}__tooltip`,
            minLabel: `.${Slider.bemBlock}__min`,
            maxLabel: `.${Slider.bemBlock}__max`,
            numberInput: `.${Slider.bemBlock}__input`
        };

        constructor(params) {
            super(params);
        }

        getClass() {
            return Slider.IS;
        }

        getWidget() {
            return this.element.querySelector(Slider.selectors.widget);
        }

        getDescription() {
            return this.element.querySelector(Slider.selectors.description);
        }

        getLabel() {
            return this.element.querySelector(Slider.selectors.label);
        }

        getErrorDiv() {
            return this.element.querySelector(Slider.selectors.errorDiv);
        }

        getTooltipDiv() {
            return this.element.querySelector(Slider.selectors.tooltipDiv);
        }

        getQuestionMarkDiv() {
            return this.element.querySelector(Slider.selectors.qm);
        }

        getNumberInput() {
            return this.element.querySelector(Slider.selectors.numberInput);
        }

        #renderValue(value, skipNumberInput) {
            const numberInput = this.getNumberInput();
            const tooltip = this.element.querySelector(Slider.selectors.valueTooltip);
            const widget = this.getWidget();
            const text = (value === null || value === undefined || value === '') ? '' : String(value);
            if (numberInput && !skipNumberInput) {
                numberInput.value = text;
            }
            if (tooltip) {
                tooltip.textContent = text;
            }
            if (widget && widget.parentElement) {
                const min = parseFloat(widget.min) || 0;
                const max = widget.max === '' ? 100 : parseFloat(widget.max);
                const pct = max > min ? (parseFloat(text) - min) / (max - min) : 0;
                widget.parentElement.style.setProperty('--cmp-slider-pct', String(Math.min(1, Math.max(0, pct || 0))));
            }
            if (widget) {
                if (text === '') {
                    widget.removeAttribute('aria-valuetext');
                } else {
                    widget.setAttribute('aria-valuetext', text);
                }
            }
        }

        #renderTicks() {
            const widget = this.getWidget();
            const track = widget && widget.parentElement;
            if (!track) {
                return;
            }
            const min = parseFloat(widget.min) || 0;
            const max = widget.max === '' ? 100 : parseFloat(widget.max);
            const step = parseFloat(widget.step);
            const steps = (max - min) / step;
            const count = Math.round(steps);
            // ticks are spread evenly, so they only match the selectable stops when the range is a multiple of the step
            const isDivisible = Math.abs(steps - count) < 1e-9;
            // too many ticks would merge into a solid bar
            if (step > 0 && isDivisible && count >= 1 && count <= Slider.MAX_TICKS) {
                track.style.setProperty('--cmp-slider-ticks', String(count));
                track.classList.add(`${Slider.bemBlock}__track--ticks`);
            } else {
                track.style.removeProperty('--cmp-slider-ticks');
                track.classList.remove(`${Slider.bemBlock}__track--ticks`);
            }
        }

        // a default value validates the model before the view subscribes, so no validity change ever fires
        #syncValidity() {
            const state = this._model.getState();
            if (state.validity && state.validity.valid !== undefined
                && this.element.getAttribute(FormView.Constants.DATA_ATTRIBUTE_VALID) === null) {
                this.updateValidity(state.validity, state);
            }
        }

        static isEmptyValue(value) {
            return value === null || value === undefined || value === '';
        }

        updateValue(value) {
            const widget = this.getWidget();
            const isEmpty = Slider.isEmptyValue(value);
            if (widget && !isEmpty) {
                widget.value = value;
            }
            // a native range cannot be empty, so its sanitized value must not stand in for an empty model
            this.#renderValue(isEmpty || !widget ? (isEmpty ? '' : value) : widget.value);
            this.updateEmptyStatus();
        }

        updateEmptyStatus() {
            if (!this.getWidget() || !this.element) {
                return;
            }
            const isEmpty = Slider.isEmptyValue(this._model ? this._model.value : this.getWidget().value);
            const filledClass = `${Slider.bemBlock}--filled`;
            const emptyClass = `${Slider.bemBlock}--empty`;
            this.element.classList.add(isEmpty ? emptyClass : filledClass);
            this.element.classList.remove(isEmpty ? filledClass : emptyClass);
        }

        updateEnabled(enabled, state) {
            super.updateEnabled(enabled, state);
            const numberInput = this.getNumberInput();
            if (numberInput) {
                numberInput.disabled = enabled === false;
            }
        }

        #syncConstraint(attribute, value) {
            [this.getWidget(), this.getNumberInput()].forEach((el) => {
                if (el) {
                    if (Slider.isEmptyValue(value)) {
                        el.removeAttribute(attribute);
                    } else {
                        el.setAttribute(attribute, value);
                    }
                }
            });
        }

        // the bounds and the step are mirrored in the labels, the progress and the ticks, so all of them are refreshed
        #refreshRange() {
            const widget = this.getWidget();
            if (!widget) {
                return;
            }
            const minLabel = this.element.querySelector(Slider.selectors.minLabel);
            const maxLabel = this.element.querySelector(Slider.selectors.maxLabel);
            if (minLabel) {
                minLabel.textContent = widget.getAttribute('min') || '';
            }
            if (maxLabel) {
                maxLabel.textContent = widget.getAttribute('max') || '';
            }
            this.#renderTicks();
            this.#renderValue(Slider.isEmptyValue(this._model.value) ? '' : widget.value);
        }

        updateMinimum(minimum) {
            this.#syncConstraint('min', minimum);
            this.#refreshRange();
        }

        updateMaximum(maximum) {
            this.#syncConstraint('max', maximum);
            this.#refreshRange();
        }

        updateStep(step) {
            this.#syncConstraint('step', step);
            this.#refreshRange();
        }

        #getAccessibleName() {
            const model = this._model;
            if (model && model.screenReaderText) {
                return window.DOMPurify ? window.DOMPurify.sanitize(model.screenReaderText, {ALLOWED_TAGS: []}) : model.screenReaderText;
            }
            const label = model && model.label && model.label.value;
            return label ? new DOMParser().parseFromString(label, 'text/html').body.textContent : 'Value';
        }

        // the auxiliary number input is not known to FormFieldBase, so its id and accessibility attributes follow the range
        #syncAuxiliaryInput() {
            const widget = this.getWidget();
            const numberInput = this.getNumberInput();
            if (!widget || !numberInput || !this._model) {
                return;
            }
            numberInput.setAttribute('id', `${this.getId()}-input`);
            numberInput.setAttribute('aria-label', this.#getAccessibleName());
            const describedBy = widget.getAttribute('aria-describedby');
            if (describedBy) {
                numberInput.setAttribute('aria-describedby', describedBy);
            } else {
                numberInput.removeAttribute('aria-describedby');
            }
            const required = widget.hasAttribute('required');
            [widget, numberInput].forEach((el) => {
                if (required) {
                    el.setAttribute('aria-required', 'true');
                } else {
                    el.removeAttribute('aria-required');
                }
            });
        }

        syncMarkupWithModel() {
            super.syncMarkupWithModel();
            this.#syncAuxiliaryInput();
        }

        updateLabel(label) {
            super.updateLabel(label);
            this.#syncAuxiliaryInput();
        }

        updateRequired(required, state) {
            super.updateRequired(required, state);
            this.#syncAuxiliaryInput();
        }

        updateDescription(descriptionText) {
            super.updateDescription(descriptionText);
            this.#syncAuxiliaryInput();
        }

        updateValidationMessage(validationMessage, state) {
            super.updateValidationMessage(validationMessage, state);
            this.#syncAuxiliaryInput();
        }

        updateReadOnly(readonly) {
            const widget = this.getWidget();
            const numberInput = this.getNumberInput();
            if (numberInput) {
                if (readonly === true) {
                    numberInput.setAttribute('aria-readonly', 'true');
                    numberInput.setAttribute('readonly', 'readonly');
                } else {
                    numberInput.removeAttribute('aria-readonly');
                    numberInput.removeAttribute('readonly');
                }
            }
            if (widget) {
                if (readonly === true) {
                    widget.setAttribute('aria-readonly', 'true');
                    widget.setAttribute('data-cmp-readonly', 'true');
                } else {
                    widget.removeAttribute('aria-readonly');
                    widget.removeAttribute('data-cmp-readonly');
                }
            }
            super.updateReadOnly(readonly);
        }

        updateValidity(validity, state) {
            [this.getWidget(), this.getNumberInput()].forEach((el) => {
                if (el) {
                    if (validity && validity.valid === false) {
                        el.setAttribute('aria-invalid', 'true');
                    } else {
                        el.removeAttribute('aria-invalid');
                    }
                }
            });
            super.updateValidity(validity, state);
        }

        setModel(model) {
            super.setModel(model);
            const widget = this.getWidget();
            if (!widget) {
                return;
            }
            widget.addEventListener('input', (e) => {
                if (this.isReadOnly()) {
                    // browsers do not block range changes on aria-readonly, so restore the model value
                    this.#renderValue(this._model.value);
                    if (this._model.value !== null && this._model.value !== undefined) {
                        widget.value = this._model.value;
                    }
                    return;
                }
                this.#renderValue(e.target.value);
            });
            widget.addEventListener('change', (e) => {
                if (this.isReadOnly()) {
                    return;
                }
                this.setModelValue(e.target.value);
                this.#syncValidity();
            });
            const numberInput = this.getNumberInput();
            if (numberInput) {
                const isNumeric = (v) => v !== '' && !isNaN(Number(v));
                // while typing: move the slider only for complete numbers; the browser clamps and snaps widget.value
                numberInput.addEventListener('input', () => {
                    if (this.isReadOnly() || !isNumeric(numberInput.value)) {
                        return;
                    }
                    widget.value = numberInput.value;
                    this.#renderValue(widget.value, true);
                });
                // on commit (blur / Enter): normalize the typed value and write it to the model
                numberInput.addEventListener('change', () => {
                    if (this.isReadOnly() || !isNumeric(numberInput.value)) {
                        numberInput.value = widget.value;
                        return;
                    }
                    widget.value = numberInput.value;
                    this.#renderValue(widget.value);
                    this.setModelValue(widget.value);
                    this.#syncValidity();
                });
                numberInput.addEventListener('focus', () => {
                    if (this.element) {
                        this.setActive();
                        this.triggerEnter();
                    }
                });
                numberInput.addEventListener('blur', () => {
                    if (this.element) {
                        this.setInactive();
                        this.triggerExit();
                    }
                });
            }
            widget.addEventListener('focus', () => {
                if (this.element) {
                    this.setActive();
                    this.triggerEnter();
                }
            });
            widget.addEventListener('blur', () => {
                if (this.element) {
                    this.setInactive();
                    this.triggerExit();
                }
            });
            const modelValue = this._model.value;
            if (modelValue === null || modelValue === undefined) {
                if (widget.value !== '') {
                    this.setModelValue(widget.value);
                }
            } else {
                // applyState() skips falsy values, so a present 0 must be applied here without dispatching a change
                widget.value = modelValue;
            }
            widget.parentElement.classList.add(`${Slider.bemBlock}__track--enhanced`);
            this.#renderTicks();
            this.#renderValue(widget.value);
            this.updateEmptyStatus();
        }

        isReadOnly() {
            return this.element && this.element.getAttribute('data-cmp-readonly') === 'true';
        }
    }

    FormView.Utils.setupField(({element, formContainer}) => {
        return new Slider({element, formContainer})
    }, Slider.selectors.self);
})();
