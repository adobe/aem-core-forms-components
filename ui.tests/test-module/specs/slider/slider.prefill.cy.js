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
describe("Form with Slider - prefill", () => {

    const pagePath = "content/forms/af/core-components-it/samples/slider/basic.html"
    const bemBlock = 'cmp-adaptiveform-slider'
    const selectors = {
        widget: `.${bemBlock}__widget`,
        input: `.${bemBlock}__input`
    }

    const previewWithPrefill = (data) => {
        cy.intercept('GET', '**/af/data/**', {statusCode: 200, body: {data}}).as('afPrefill');
        return cy.previewForm(pagePath, {params: ['dataRef=service://sliderprefillstub']});
    };

    const getSlider = (formContainer, name) => Object.values(formContainer._fields)
        .find(field => field.getModel().name === name);

    it("should show a prefilled value", () => {
        previewWithPrefill({slider1: 60}).then(formContainer => {
            const slider = getSlider(formContainer, 'slider1');
            cy.wrap(null).should(() => expect(Number(slider.getModel().value)).to.equal(60));
            cy.get(`#${slider.getId()}`).find(selectors.widget).should('have.value', '60');
            cy.get(`#${slider.getId()}`).find(selectors.input).should('have.value', '60');
        });
    });

    it("should show a prefilled zero instead of the authored default", () => {
        previewWithPrefill({slider1: 0}).then(formContainer => {
            const slider = getSlider(formContainer, 'slider1');
            cy.wrap(null).should(() => expect(Number(slider.getModel().value)).to.equal(0));
            cy.get(`#${slider.getId()}`).find(selectors.widget).should('have.value', '0');
            cy.get(`#${slider.getId()}`).find(selectors.input).should('have.value', '0');
            cy.get(`#${slider.getId()}`).find(`.${bemBlock}__tooltip`).should('have.text', '0');
            cy.get(`#${slider.getId()}`).find(selectors.widget).should('have.attr', 'aria-valuetext', '0');
            cy.get(`#${slider.getId()}`).should('have.class', `${bemBlock}--filled`);
        });
    });
})
