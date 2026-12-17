/*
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
 */
/* global cy, Cypress, expect */

require('cypress-wait-until');

describe('Resource-type-scoped model export exclusions', () => {
    const root = '/content/forms/af/core-components-it/samples';
    const policy = require('../../libs/fixtures/model-export-exclusions.json');
    const excluded = policy.excludedProperties.map(pointer => pointer.slice(1));
    const pages = ['actions/submit/email', 'container/custom', 'databinding/basic', 'panelcontainer/complex'];
    const baseline = {};
    const stored = {};
    const auth = {
        username: Cypress.env('crx.username') || 'admin',
        password: Cypress.env('crx.password') || 'admin'
    };
    const contextPath = Cypress.env('crx.contextPath') || '';
    const componentPath = page => `${contextPath}${root}/${page}/jcr:content/guideContainer`;
    const request = (url, headers = {}) => cy.request({url, auth, headers});
    const submission = {'x-adobe-form-definition': 'submission'};

    function components(model) {
        const children = Array.isArray(model.items) ? model.items : Object.values(model[':items'] || {});
        return [model].concat(...children.map(components));
    }

    function checkFiltered(model, original) {
        const previous = components(original);
        const current = components(model);
        expect(current).to.have.length(previous.length);
        current.forEach((component, index) => {
            const expected = Object.assign({}, previous[index].properties);
            if (component.fieldType === 'form' || component.fieldType === 'panel') {
                excluded.forEach(property => delete expected[property]);
            }
            expect(component.properties || {}, component.name || component.fieldType).to.deep.equal(expected);
        });
    }

    function waitForPolicy(enabled) {
        return cy.waitUntil(() => request(`${componentPath(pages[0])}.model.json`, submission).then(({body}) =>
            Object.prototype.hasOwnProperty.call(body.properties, 'fd:submit') !== enabled
        ), {timeout: 10000, interval: 250, errorMsg: `Export policy did not become ${enabled ? 'active' : 'inactive'}`});
    }

    before(() => {
        pages.forEach(page => {
            request(`${componentPath(page)}.model.json`, submission).then(({body}) => { baseline[page] = body; });
            request(`${componentPath(page)}.infinity.json`).then(({body}) => { stored[page] = body; });
        });
    });

    after(() => {
        cy.task('removeModelExportExclusionPolicy');
    });

    describe('without a policy', () => {
        it('exports all customer properties on the existing proxy components', () => {
            const properties = [].concat(...pages.map(page => components(baseline[page])))
                .reduce((keys, component) => keys.concat(Object.keys(component.properties || {})), []);
            excluded.forEach(property => expect(properties).to.include(property));
            const email = baseline[pages[0]].properties['fd:submit'].email;
            expect(email.mailto).to.deep.equal(['abc@abc.om']);
            expect(email.cc).to.deep.equal(['security-cc@example.invalid']);
            expect(email.bcc).to.deep.equal(['security-bcc@example.invalid']);
            expect(baseline['container/custom'].properties.captchaSiteKey).to.equal('public-site-key');
            const panels = components(baseline['panelcontainer/complex']);
            expect(panels.find(component => component.name === 'panelcontainer1674624317616').properties.workflowModel)
                .to.equal('/var/workflow/models/security-test-outer');
            expect(panels.find(component => component.name === 'panelcontainer1675236396214').properties.schemaRef)
                .to.equal('/content/dam/formsanddocuments/security-test-inner-schema.json');
        });
    });

    describe('with the OOTB resource-type policy', () => {
        before(() => {
            cy.task('createModelExportExclusionPolicy', policy);
            waitForPolicy(true);
        });

        after(() => {
            cy.task('removeModelExportExclusionPolicy');
            waitForPolicy(false);
        });

        pages.forEach(page => {
            it(`filters ${page} component exports, including submission view`, () => {
                [{}, submission].forEach(headers => {
                    request(`${componentPath(page)}.model.json`, headers).then(({body}) => checkFiltered(body, baseline[page]));
                });
            });

            it(`filters the complete ${page} page model`, () => {
                request(`${contextPath}${root}/${page}.model.json`, submission).then(({body}) => {
                    const form = components(body).find(component => component.fieldType === 'form');
                    checkFiltered(form, baseline[page]);
                });
            });

            it(`does not change ${page} server-side configuration`, () => {
                request(`${componentPath(page)}.infinity.json`).then(({body}) => expect(body).to.deep.equal(stored[page]));
            });
        });

        it('filters both existing nested panels but preserves the nonmatching text field', () => {
            request(`${componentPath('panelcontainer/complex')}.model.json`, submission).then(({body}) => {
                const nodes = components(body);
                const outer = nodes.find(node => node.name === 'panelcontainer1674624317616');
                const inner = nodes.find(node => node.name === 'panelcontainer1675236396214');
                const field = nodes.find(node => node.name === 'textinput1674624776287');
                expect(outer.properties).not.to.have.property('workflowModel');
                expect(inner.properties).not.to.have.property('schemaRef');
                expect(field.properties.workflowModel).to.equal('Unmatched field property');
            });
        });

        it('still initializes the existing email form and accepts input', () => {
            cy.previewForm(`${root}/actions/submit/email.html`);
            cy.get('input[name="firstName"]').should('be.visible').type('Visible input').should('have.value', 'Visible input');
        });
    });

    describe('after removing the policy', () => {
        it('restores the original exports for every existing form', () => {
            pages.forEach(page => {
                request(`${componentPath(page)}.model.json`, submission).then(({body}) => {
                    expect(components(body).map(component => component.properties))
                        .to.deep.equal(components(baseline[page]).map(component => component.properties));
                });
            });
        });
    });
});
