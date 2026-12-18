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
    const root = '/content/forms/af/core-components-it/samples';
    const excluded = ['restEndpointPostUrl', 'restEndpointConfigPath', 'workflowModel', 'schemaRef', 'fd:schemaRef'];
    const pages = ['actions/submit/email', 'container/custom', 'databinding/basic', 'panelcontainer/complex'];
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

    function checkFiltered(model, page) {
        expect(model.fieldType).to.equal('form');
        expect(model.properties['fd:path']).to.equal(`${root}/${page}/jcr:content/guideContainer`);
        components(model).forEach(component => {
            if (component.fieldType === 'form' || component.fieldType === 'panel') {
                excluded.forEach(property => expect(component.properties || {}, component.name || component.fieldType)
                    .not.to.have.property(property));
                if (Object.prototype.hasOwnProperty.call(component.properties || {}, 'fd:submit')) {
                    expect(component.properties['fd:submit']).to.deep.equal({});
                }
            }
        });
    }

    function checkPolicyIsolation(model, submissionView = false) {
        const nodes = components(model);
        const raw = stored['panelcontainer/complex'];
        const cases = [
            [model, raw, 'formNote'],
            [nodes.find(node => node.name === 'panelcontainer1674624317616'), raw.panelcontainer1, 'panelNote'],
            [nodes.find(node => node.name === 'panelcontainer1675236396214'), raw.panelcontainer1.panelcontainer2, 'panelNote'],
            [nodes.find(node => node.name === 'textinput1674624776287'), raw.panelcontainer1.textinput, null]
        ];
        cases.forEach(([component, authored, excludedProperty]) => {
            ['formNote', 'panelNote'].forEach(property => {
                if (!submissionView && property === excludedProperty) {
                    expect(component.properties, component.name || component.fieldType).not.to.have.property(property);
                } else {
                    expect(component.properties, component.name || component.fieldType).to.have.property(property, authored[property]);
                }
            });
        });
    }

    function checkSubmission(model, page) {
        expect(model.fieldType).to.equal('form');
        expect(model.properties['fd:path']).to.equal(`${root}/${page}/jcr:content/guideContainer`);
        if (page === 'actions/submit/email') {
            const email = model.properties['fd:submit'].email;
            ['mailto', 'cc', 'bcc'].forEach(property => expect(email[property]).to.deep.equal(stored[page][property]));
        } else if (page === 'container/custom') {
            ['restEndpointPostUrl', 'restEndpointConfigPath', 'workflowModel']
                .forEach(property => expect(model.properties[property]).to.equal(stored[page][property]));
            expect(model.properties['fd:submit'].actionType).to.equal(stored[page].actionType);
        } else if (page === 'databinding/basic') {
            expect(model.properties.schemaRef).to.equal(stored[page].schemaRef);
            expect(model.properties['fd:schemaRef']).to.equal(stored[page].schemaRef);
        } else if (page === 'panelcontainer/complex') {
            const nodes = components(model);
            const outer = nodes.find(node => node.name === 'panelcontainer1674624317616');
            const inner = nodes.find(node => node.name === 'panelcontainer1675236396214');
            expect(outer.properties.workflowModel).to.equal(stored[page].panelcontainer1.workflowModel);
            expect(inner.properties.schemaRef).to.equal(stored[page].panelcontainer1.panelcontainer2.schemaRef);
            checkPolicyIsolation(model, true);
        }
    }

    before(() => {
        pages.forEach(page => {
            request(`${componentPath(page)}.infinity.json`).then(({body}) => { stored[page] = body; });
        });
    });

    describe('server-side configuration', () => {
        it('retains the customer values on the existing resources', () => {
            const email = stored[pages[0]];
            expect(email.mailto).to.deep.equal(['abc@abc.om']);
            expect(email.cc).to.deep.equal(['security-cc@example.invalid']);
            expect(email.bcc).to.deep.equal(['security-bcc@example.invalid']);
            const rest = stored['container/custom'];
            expect(rest.restEndpointPostUrl).to.equal('asaslasjlassa');
            expect(rest.restEndpointConfigPath).to.equal('/conf/core-components-it/settings/cloudconfigs/security-test');
            expect(rest.workflowModel).to.equal('/var/workflow/models/security-test');
            expect(stored['databinding/basic'].schemaRef)
                .to.equal('/content/dam/formsanddocuments/core-components-it/samples/databinding/sample.schema.json');
            const outer = stored['panelcontainer/complex'].panelcontainer1;
            expect(outer.workflowModel)
                .to.equal('/var/workflow/models/security-test-outer');
            expect(outer.panelcontainer2.schemaRef)
                .to.equal('/content/dam/formsanddocuments/security-test-inner-schema.json');
        });

        it('stores the contrasting properties used by the independent factory policies', () => {
            const form = stored['panelcontainer/complex'];
            [
                [form, 'form-private', 'form-visible'],
                [form.panelcontainer1, 'outer-visible', 'outer-private'],
                [form.panelcontainer1.panelcontainer2, 'inner-visible', 'inner-private'],
                [form.panelcontainer1.textinput, 'field-form-visible', 'field-panel-visible']
            ].forEach(([component, formNote, panelNote]) => {
                expect(component.formNote).to.equal(formNote);
                expect(component.panelNote).to.equal(panelNote);
            });
            expect(form.dorTemplateRef).to.equal('private-form-template');
            expect(form.panelcontainer1.dorExcludeTitle).to.equal(true);
        });
    });

    describe('with the always-on OOTB resource-type policies', () => {
        pages.forEach(page => {
            it(`filters ordinary ${page} component exports`, () => {
                request(`${componentPath(page)}.model.json`).then(({body}) => checkFiltered(body, page));
            });

            it(`preserves ${page} submission configuration in component and page exports`, () => {
                request(`${componentPath(page)}.model.json`, submission).then(({body}) => checkSubmission(body, page));
                request(`${contextPath}${root}/${page}.model.json`, submission).then(({body}) => {
                    const form = components(body).find(component => component.fieldType === 'form');
                    checkSubmission(form, page);
                });
            });

            it(`filters the complete ${page} page model`, () => {
                request(`${contextPath}${root}/${page}.model.json`).then(({body}) => {
                    const form = components(body).find(component => component.fieldType === 'form');
                    checkFiltered(form, page);
                });
            });

            it(`does not change ${page} server-side configuration`, () => {
                request(`${componentPath(page)}.infinity.json`).then(({body}) => expect(body).to.deep.equal(stored[page]));
            });
        });

        it('filters both existing nested panels but preserves the nonmatching text field', () => {
            request(`${componentPath('panelcontainer/complex')}.model.json`).then(({body}) => {
                const nodes = components(body);
                const outer = nodes.find(node => node.name === 'panelcontainer1674624317616');
                const inner = nodes.find(node => node.name === 'panelcontainer1675236396214');
                const field = nodes.find(node => node.name === 'textinput1674624776287');
                expect(outer.properties).not.to.have.property('workflowModel');
                expect(inner.properties).not.to.have.property('schemaRef');
                expect(field.properties.workflowModel).to.equal('Unmatched field property');
            });
        });

        it('applies distinct form and panel factory policies without crossing component types', () => {
            request(`${componentPath('panelcontainer/complex')}.model.json`)
                .then(({body}) => checkPolicyIsolation(body));
            request(`${contextPath}${root}/panelcontainer/complex.model.json`).then(({body}) => {
                checkPolicyIsolation(components(body).find(component => component.fieldType === 'form'));
            });
        });

        it('applies a property wildcard only to the matching component and preserves submission exports', () => {
            const url = `${componentPath('panelcontainer/complex')}.model.json`;
            request(url).then(({body}) => {
                expect(body.properties['fd:dor']).to.deep.equal({});
                const panel = components(body).find(component => component.name === 'panelcontainer1674624317616');
                expect(panel.properties['fd:dor']).to.deep.equal({dorExcludeTitle: true});
            });
            request(url, submission).then(({body}) => {
                expect(body.properties['fd:dor']).to.deep.equal({dorTemplateRef: 'private-form-template'});
            });
        });

        it('preserves public configuration on the existing REST form', () => {
            request(`${componentPath('container/custom')}.model.json`).then(({body}) => {
                expect(body.properties.captchaSiteKey).to.equal('public-site-key');
                expect(body.properties.restEndPointSource).to.equal(stored['container/custom'].restEndPointSource);
            });
        });

        it('still initializes the existing email form and accepts input', () => {
            cy.previewForm(`${root}/actions/submit/email.html`);
            cy.get('input[name="firstName"]').should('be.visible').type('Visible input').should('have.value', 'Visible input');
        });
    });

});
