/*******************************************************************************
 * Copyright 2026 Adobe
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 ******************************************************************************/
describe("Form with a repeatable Slider", () => {

    const pagePath = "content/forms/af/core-components-it/samples/slider/repeatable.html"
    const bemBlock = 'cmp-adaptiveform-slider'
    const selectors = {
        slider: `[data-cmp-is="adaptiveFormSlider"]`,
        widget: `.${bemBlock}__widget`,
        input: `.${bemBlock}__input`
    }

    let formContainer = null

    beforeEach(() => {
        cy.previewForm(pagePath).then(p => {
            formContainer = p;
        })
    });

    it("should give the number input of a repeated instance its own id and references", () => {
        cy.get(selectors.slider).should('have.length', 1);
        cy.wrap(null).then(() => {
            const panelView = Object.values(formContainer._fields)
                .find(field => field.getModel().fieldType === 'panel' && field.getInstanceManager);
            panelView.getInstanceManager().addInstance();
        });
        cy.get(selectors.slider).should('have.length', 2);
        cy.get(selectors.slider).then($sliders => {
            const [firstId, secondId] = Array.from($sliders).map(el => el.id);
            expect(secondId).to.not.equal(firstId);
            const second = $sliders.eq(1);
            const input = second.find(selectors.input);
            const widget = second.find(selectors.widget);
            expect(input.attr('id'), "input id").to.equal(`${secondId}-input`);
            expect(widget.attr('id'), "widget id").to.equal(`${secondId}-widget`);
            expect(input.attr('aria-describedby') || '', "references of the input")
                .to.equal(widget.attr('aria-describedby') || '');
            expect(input.attr('aria-describedby') || '', "no reference to the first instance")
                .to.not.contain(firstId);
        });
    });
})
