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

import SubmissionEvidence from '../src/SubmissionEvidence';

const SERVICE = {
    verifierName: 'EU Digital Identity Wallet',
    authorizeUrl: '/content/forms/af/x/jcr:content/guideContainer.fdverify.json?op=authorize&return=%2Fx.html',
    bindingHeader: 'X-FD-Verify-Binding'
};

function setup() {
    const fields = [
        {name: 'givenName', value: '', properties: {'fd:verification': {claim: 'givenName'}}},
        {name: 'email', value: '', properties: {}}
    ];
    const form = {
        properties: {'fd:verificationService': SERVICE},
        subscribe: jest.fn(),
        visit: (cb) => fields.forEach(cb),
        setAdditionalSubmitMetadata: jest.fn()
    };
    const element = document.createElement('form');
    element.innerHTML = '<div data-cmp-is="adaptiveFormTextInput"><input name="givenName"></div>';
    document.body.appendChild(element);
    const evidence = new SubmissionEvidence(form, element, '/x');
    const tool = (name) => evidence.tools().find((t) => t.name === name);
    return {evidence, form, fields, tool};
}

function respond(body, ok = true) {
    return Promise.resolve({ok, json: () => Promise.resolve(body)});
}

beforeEach(() => {
    jest.spyOn(SubmissionEvidence, 'sleep').mockResolvedValue(undefined);
});

afterEach(() => {
    document.body.innerHTML = '';
    sessionStorage.clear();
    jest.restoreAllMocks();
    delete global.fetch;
});

test('fill_field_with_source refuses verified fields and points the agent at request_verification', async () => {
    const {tool, fields} = setup();
    const out = await tool('fill_field_with_source').execute({field: 'givenName', value: 'Erika', origin: 'assistant'});
    expect(out).toMatchObject({success: false, error: 'VERIFICATION_REQUIRED'});
    expect(fields[0].value).toBe('');
});

test('request_verification shows the wallet dialog in-page, waits for approval and fills the verified fields', async () => {
    const {tool, fields, form} = setup();
    const calls = [];
    let polls = 0;
    global.fetch = jest.fn((url, init = {}) => {
        calls.push({url, init});
        if (url.includes('csrf')) {
            return respond({token: 'tok'});
        }
        if (url.includes('op=start')) {
            return respond({challengeId: 'ch_1', binding: 'bk_1',
                consentUrl: 'http://localhost/bin/forms/fdverify/openid4vp?op=consent&tx=tx_1'});
        }
        polls += 1;
        if (polls === 1) {
            expect(document.querySelector('.cmp-adaptiveform-verify-dialog iframe').src).toContain('op=consent');
            return respond({state: 'pending'});
        }
        return respond({state: 'verified', fields: [
            {name: 'givenName', status: 'verified', value: 'Erika', verifier: SERVICE.verifierName, evidence: 'ev.1'}]});
    });

    const out = await tool('request_verification').execute({});

    expect(out).toMatchObject({success: true, status: 'verified', filled: [{field: 'givenName', value: 'Erika'}]});
    expect(fields[0].value).toBe('Erika');
    const start = calls.find((c) => c.url.includes('op=start'));
    expect(start.url).not.toContain('op=authorize');
    expect(start.init.headers['CSRF-Token']).toBe('tok');
    expect(JSON.parse(start.init.body).returnUrl).toContain('/bin/forms/fdverify/openid4vp?op=done');
    const status = calls.filter((c) => c.url.includes('op=status'));
    expect(status[0].init.headers['X-FD-Verify-Binding']).toBe('bk_1');
    expect(form.setAdditionalSubmitMetadata).toHaveBeenLastCalledWith(
        {fdVerification: expect.objectContaining({evidence: ['ev.1']})});
    expect(document.querySelector('.cmp-adaptiveform-verify-dialog')).toBeNull();
    expect(document.querySelector('.cmp-adaptiveform-verify').textContent).toContain('Verified by');
});

test('request_verification stops when the person cancels the dialog', async () => {
    const {tool, fields} = setup();
    SubmissionEvidence.sleep.mockReturnValue(new Promise(() => {}));
    global.fetch = jest.fn((url) => (url.includes('op=start')
        ? respond({challengeId: 'ch_1', binding: 'bk_1', consentUrl: 'http://localhost/consent'})
        : respond({}, false)));

    const pending = tool('request_verification').execute({});
    await new Promise((r) => setTimeout(r, 0));
    const cancel = [...document.querySelectorAll('.cmp-adaptiveform-verify-dialog button')]
        .find((b) => b.textContent === 'Cancel');
    cancel.click();

    expect(await pending).toMatchObject({success: false, status: 'cancelled'});
    expect(fields[0].value).toBe('');
    expect(document.querySelector('.cmp-adaptiveform-verify-dialog')).toBeNull();
});
