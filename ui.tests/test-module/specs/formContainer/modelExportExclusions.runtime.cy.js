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

describe('Resource-type-scoped model export exclusions', () => {
    const root = '/content/forms/af/core-components-it/samples/model-export-exclusions';
    const excluded = ['fd:submit', 'restEndpointPostUrl', 'restEndpointConfigPath', 'workflowModel', 'schemaRef', 'fd:schemaRef'];
    const auth = {
        username: Cypress.env('crx.username') || 'admin',
        password: Cypress.env('crx.password') || 'admin'
    };
    const contextPath = Cypress.env('crx.contextPath') || '';
    const componentPath = page => `${contextPath}${root}/${page}/jcr:content/guideContainer`;
    const request = (url, headers = {}) => cy.request({url, auth, headers});
    const submission = {'x-adobe-form-definition': 'submission'};

    function checkFiltered(model) {
        expect(model.properties.publicNotice).to.equal('Keep this public');
        expect(model.properties.captchaSiteKey).to.equal('public-site-key');
        excluded.forEach(property => expect(model.properties, property).not.to.have.property(property));
    }

    function components(model) {
        const children = Array.isArray(model.items) ? model.items : Object.values(model[':items'] || {});
        return [model].concat(...children.map(components));
    }

    it('retains the customer configuration on a nonmatching resource type', () => {
        request(`${componentPath('control')}.model.json`, submission).then(({body}) => {
            excluded.forEach(property => {
                expect(body.properties, property).to.have.property(property);
            });
            expect(body.properties['fd:submit'].email.mailto).to.deep.equal(['security-recipient@example.invalid']);
            expect(body.properties['fd:submit'].email.cc).to.deep.equal(['security-cc@example.invalid']);
            expect(body.properties['fd:submit'].email.bcc).to.deep.equal(['security-bcc@example.invalid']);
        });
    });

    ['filtered', 'inherited'].forEach(page => {
        it(`excludes the customer properties across ${page} form exports, including submission view`, () => {
            [{}, submission].forEach(headers => {
                request(`${componentPath(page)}.model.json`, headers).then(({body}) => checkFiltered(body));
            });
        });

        it(`filters the live FormStructureParser definition embedded by HTL for ${page}`, () => {
            request(`${componentPath(page)}.model-export.html`, submission).then(({body}) => {
                const definition = Cypress.$(body).filter('[data-model-export-definition]').attr('data-model-export-definition');
                expect(definition, 'HTL embedded definition').to.be.a('string').and.not.be.empty;
                checkFiltered(JSON.parse(definition));
            });
        });

        it(`excludes the customer values from the complete ${page} page model`, () => {
            request(`${contextPath}${root}/${page}.model.json`, submission).then(({body}) => {
                checkFiltered(components(body).find(component => component.fieldType === 'form'));
                const serialized = JSON.stringify(body);
                ['security-recipient@example.invalid', 'security-cc@example.invalid', 'security-bcc@example.invalid',
                    'http://10.0.0.10:4502/bin/security-test-submit',
                    '/conf/core-components-it/settings/cloudconfigs/security-test',
                    '/var/workflow/models/security-test'].forEach(value => expect(serialized).not.to.contain(value));
            });
        });

        it(`retains server-side configuration for the ${page} form`, () => {
            request(`${componentPath(page)}.json`).then(({body}) => {
                expect(body.mailto).to.deep.equal(['security-recipient@example.invalid']);
                expect(body.restEndpointPostUrl).to.equal('http://10.0.0.10:4502/bin/security-test-submit');
                expect(body.restEndpointConfigPath).to.equal('/conf/core-components-it/settings/cloudconfigs/security-test');
                expect(body.workflowModel).to.equal('/var/workflow/models/security-test');
                expect(body.schemaRef).to.equal('/content/dam/formsanddocuments/core-components-it/samples/databinding/sample.schema.json');
            });
        });
    });

    it('filters nested panels by their own resource type without filtering unrelated fields', () => {
        request(`${componentPath('filtered')}.model.json`).then(({body}) => {
            const nodes = components(body);
            const outer = nodes.find(node => node.name === 'outer');
            const inner = nodes.find(node => node.name === 'inner');
            const field = nodes.find(node => node.name === 'publicField');
            expect(outer.properties).not.to.have.property('workflowModel');
            expect(outer.properties.publicNotice).to.equal('Keep outer public');
            expect(inner.properties).not.to.have.property('schemaRef');
            expect(inner.properties.publicNotice).to.equal('Keep inner public');
            expect(field.properties.workflowModel).to.equal('Unmatched field property');
        });
    });

    it('still initializes and accepts input in the filtered form', () => {
        cy.previewForm(`${root}/filtered.html`);
        cy.get('input[name="publicField"]').should('be.visible').type('Visible input').should('have.value', 'Visible input');
    });
});
