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
/* global cy, expect */
describe('Accessibility sample heading levels', () => {
    const pagePath = 'content/forms/af/core-components-it/samples/accessibility.html';
    let formContainer;

    beforeEach(() => {
        cy.previewForm(pagePath).then(container => {
            formContainer = container;
        });
    });

    it('should provide the required level on every ARIA heading', () => {
        cy.get('[role="heading"]').each(heading => {
            cy.wrap(heading).should('have.attr', 'aria-level', '2');
        });
    });

    it('should retain heading semantics on the Simple panel label', () => {
        cy.contains('.cmp-container__label', 'Simple panel heading')
            .should('be.visible')
            .and('have.prop', 'tagName', 'LABEL')
            .and('have.attr', 'role', 'heading')
            .and('have.attr', 'aria-level', '2')
            .parent('.cmp-container__label-container')
            .should($container => {
                expect($container).not.to.have.attr('role');
                expect($container).not.to.have.attr('aria-level');
            });
    });

    it('should retain heading semantics on the Responsive Grid panel wrapper', () => {
        cy.contains('.cmp-container__label', 'Responsive Grid panel heading')
            .should('be.visible')
            .should($label => {
                expect($label).not.to.have.attr('role');
                expect($label).not.to.have.attr('aria-level');
            })
            .parent('.cmp-container__label-container')
            .should('have.attr', 'role', 'heading')
            .and('have.attr', 'aria-level', '2');
    });

    it('should leave ordinary field labels unchanged', () => {
        ['Simple panel field', 'Responsive Grid panel field'].forEach(title => {
            cy.contains('.cmp-adaptiveform-textinput__label', title)
                .should('be.visible')
                .should($label => {
                    expect($label).not.to.have.attr('role');
                    expect($label).not.to.have.attr('aria-level');
                });
        });
    });

    it('should preserve the heading level when panel titles change', () => {
        ['headingLevelSimplePanel', 'headingLevelResponsivePanel'].forEach(name => {
            cy.then(() => {
                const panel = Object.values(formContainer.getAllFields())
                    .find(field => field.getModel().name === name);
                expect(panel, `${name} view`).to.exist;
                const model = panel.getModel();
                model.label = {...model.label, value: `${name} updated`};
                return panel.getId();
            }).then(id => {
                cy.get(`#${id}`).find('.cmp-container__label')
                    .should('have.text', `${name} updated`);
                cy.get(`#${id}`).find('[role="heading"]')
                    .should('have.length', 1)
                    .and('have.attr', 'aria-level', '2');
            });
        });
    });
});
