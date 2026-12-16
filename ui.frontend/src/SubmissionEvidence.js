/*******************************************************************************
 * Copyright 2025 Adobe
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

const ORIGINS = ['assistant', 'documentExtraction', 'profileLookup'];
const MAX_CANDIDATES = 5;
const POLL_MS = 2000;
// Where the wallet sends its own tab after approval; the form keeps waiting in this tab.
const DONE_PATH = '/bin/forms/fdverify/openid4vp?op=done';
const CSRF_PATH = '/libs/granite/csrf/token.json';

/**
 * Records where each field value came from and sends it with the submit (submitMetadata.fdVerification.fields).
 * The server prints it in the Document of Record as browser-reported evidence; verified values stay server-attested.
 * Active only on forms that export fd:verificationService.
 */
export default class SubmissionEvidence {

    static attach(formContainer) {
        const form = formContainer.getModel();
        if (!form || !form.properties || !form.properties['fd:verificationService']) {
            return null;
        }
        return new SubmissionEvidence(form, formContainer.getFormElement(), formContainer.getPath());
    }

    constructor(form, element, path) {
        this.form = form;
        // Kept per tab so sources survive the verifier sign-in redirect (the page restores typed values on return).
        this.storeKey = 'fdv-evidence:' + path;
        this.fields = this.load();
        this.evidence = {};
        this.lastDomTrusted = true;
        this.pendingTool = null;
        if (element) {
            const track = (e) => { this.lastDomTrusted = e.isTrusted; };
            element.addEventListener('input', track, true);
            element.addEventListener('change', track, true);
        }
        form.subscribe((action) => this.onFieldChanged(action.payload), 'fieldChanged');
        form.subscribe(() => this.save(null), 'submitSuccess');
        if (Object.keys(this.fields).length > 0) {
            this.publish();
        }
        this.element = element;
        this.tools = () => [this.fillWithSourceTool(), this.requestVerificationTool()];
    }

    onFieldChanged(payload) {
        const state = payload && payload.field;
        const change = payload && (payload.changes || []).find((c) => c.propertyName === 'value');
        if (!state || !state.name || !change) {
            return;
        }
        const current = this.fields[state.name];
        if (!this.pendingTool && payload.eventSource !== 'ui' && current
            && current.value === SubmissionEvidence.text(change.currentValue)) {
            return;
        }
        let entry;
        if (this.pendingTool) {
            entry = this.pendingTool;
        } else if (payload.eventSource === 'ui') {
            entry = {origin: this.lastDomTrusted ? 'directInput' : 'assistant'};
        } else {
            entry = {origin: state.rules && state.rules.value ? 'ruleDerived' : 'assistant'};
        }
        this.record(state.name, change.currentValue, entry);
    }

    record(name, value, entry) {
        const now = new Date().toISOString();
        const current = this.fields[name];
        if (entry.origin === 'directInput' && current && current.origin !== 'directInput') {
            current.review = 'user_reviewed_modified';
            current.at = now;
            if (current.conflict) {
                current.conflict.resolved = true;
            }
        } else if (!current || entry.origin !== 'directInput') {
            const next = {origin: entry.origin, firstValue: SubmissionEvidence.text(value), at: now};
            ['sourceRef', 'confidence', 'conflict'].forEach((k) => {
                if (entry[k] !== undefined) {
                    next[k] = entry[k];
                }
            });
            this.fields[name] = next;
        } else {
            current.at = now;
        }
        this.fields[name].value = SubmissionEvidence.text(value);
        this.publish();
        this.save(this.fields);
    }

    publish() {
        const evidence = Object.values(this.evidence);
        this.form.setAdditionalSubmitMetadata({fdVerification: evidence.length
            ? {fields: this.fields, evidence} : {fields: this.fields}});
    }

    load() {
        try {
            return JSON.parse(sessionStorage.getItem(this.storeKey)) || {};
        } catch (e) {
            return {};
        }
    }

    save(fields) {
        try {
            if (fields) {
                sessionStorage.setItem(this.storeKey, JSON.stringify(fields));
            } else {
                sessionStorage.removeItem(this.storeKey);
            }
        } catch (e) {
            // storage unavailable: sources are still sent with this page's submit
        }
    }

    static text(value) {
        return value == null ? '' : String(value);
    }

    findField(ref) {
        let found;
        this.form.visit((f) => {
            if (!found && !f.isContainer && (f.id === ref || f.name === ref)) {
                found = f;
            }
        });
        return found;
    }

    requestVerificationTool() {
        const service = this.form.properties['fd:verificationService'];
        return {
            name: 'request_verification',
            description: 'Use for fields with properties["fd:verification"]; never type those values yourself. '
                + 'Shows the ' + (service.verifierName || 'wallet') + ' approval dialog on this page (link and QR code). '
                + 'Tell the person to approve in their wallet. This call waits for the approval and then fills every '
                + 'verified field; continue with the rest of the form afterwards.',
            annotations: {readOnlyHint: false, consequentialHint: true},
            inputSchema: {
                type: 'object',
                properties: {field: {type: 'string', description: 'optional; one approval fills every verified field'}}
            },
            execute: async () => {
                if (this.verificationInProgress) {
                    return {success: false, error: 'VERIFICATION_IN_PROGRESS',
                        next: 'The approval dialog is already open. Ask the person to approve in their wallet.'};
                }
                this.verificationInProgress = true;
                try {
                    return await this.verifyInPage(service);
                } catch (e) {
                    return {success: false, error: 'VERIFICATION_FAILED', message: e && e.message,
                        next: 'Tell the person verification did not work; they can type the values themselves.'};
                } finally {
                    this.verificationInProgress = false;
                }
            }
        };
    }

    async verifyInPage(service) {
        const endpoint = new URL(service.authorizeUrl, window.location.href);
        endpoint.search = '';
        const headers = {'Content-Type': 'application/json'};
        const csrf = await SubmissionEvidence.csrfToken();
        if (csrf) {
            headers['CSRF-Token'] = csrf;
        }
        const startRes = await fetch(endpoint.href + '?op=start', {
            method: 'POST', credentials: 'same-origin', headers,
            body: JSON.stringify({fields: [], returnUrl: window.location.origin + DONE_PATH})
        });
        const started = await startRes.json().catch(() => ({}));
        if (!startRes.ok || !started.challengeId) {
            return {success: false, error: started.code || 'VERIFIER_UNAVAILABLE', message: started.message,
                next: 'Verification could not start. The person can type these values themselves.'};
        }
        const dialog = this.openDialog(started.consentUrl, service.verifierName);
        const deadline = Date.parse(started.expiresAt) || Date.now() + 15 * 60 * 1000;
        const statusUrl = endpoint.href + '?op=status&challenge=' + encodeURIComponent(started.challengeId);
        try {
            for (;;) {
                const outcome = await Promise.race([SubmissionEvidence.sleep(POLL_MS), dialog.cancelled]);
                if (outcome === 'cancelled') {
                    return {success: false, status: 'cancelled',
                        next: 'The person closed the approval dialog. Ask before calling request_verification again.'};
                }
                if (Date.now() > deadline) {
                    return {success: false, status: 'expired', next: 'The approval expired. Call request_verification again.'};
                }
                const res = await fetch(statusUrl, {credentials: 'same-origin', cache: 'no-store',
                    headers: {[service.bindingHeader || 'X-FD-Verify-Binding']: started.binding}}).catch(() => null);
                const st = res && res.ok ? await res.json().catch(() => null) : null;
                if (!st || st.state === 'pending') {
                    continue;
                }
                if (st.state !== 'verified') {
                    return {success: false, status: st.state, code: st.code,
                        next: st.nextStep || 'The person did not approve. They can type these values themselves.'};
                }
                return this.applyVerified(st.fields || [], service.verifierName);
            }
        } finally {
            dialog.close();
        }
    }

    applyVerified(fields, verifierName) {
        const filled = [];
        const missing = [];
        fields.forEach((f) => {
            const field = this.findField(f.name);
            if (!field || f.status !== 'verified') {
                missing.push(f.name);
                return;
            }
            this.pendingTool = {origin: 'verifier'};
            try {
                field.value = f.value;
            } finally {
                this.pendingTool = null;
            }
            this.evidence[f.name] = f.evidence;
            this.badge(f.name, f.verifier || verifierName);
            filled.push({field: f.name, value: field.value});
        });
        this.publish();
        return {success: true, status: 'verified', filled, notInCredential: missing,
            next: 'Verified fields are filled' + (missing.length ? '; the credential had no value for '
                + missing.join(', ') + ', ask the person for those' : '')
                + '. Do not change them. Continue with the other fields, then submit.'};
    }

    /** In-page approval dialog with the verifier's consent page (QR code and wallet link). */
    openDialog(consentUrl, verifierName) {
        const overlay = document.createElement('div');
        overlay.className = 'cmp-adaptiveform-verify-dialog';
        overlay.setAttribute('role', 'dialog');
        overlay.setAttribute('aria-modal', 'true');
        overlay.setAttribute('aria-label', 'Verify with ' + verifierName);
        overlay.style.cssText = 'position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.45);'
            + 'display:flex;align-items:center;justify-content:center';
        const box = document.createElement('div');
        box.style.cssText = 'background:#fff;border-radius:10px;width:min(620px,94vw);height:min(760px,92vh);'
            + 'display:flex;flex-direction:column;overflow:hidden;box-shadow:0 10px 40px rgba(0,0,0,.3)';
        const bar = document.createElement('div');
        bar.style.cssText = 'display:flex;gap:12px;align-items:center;padding:10px 14px;border-bottom:1px solid #ddd;'
            + 'font:14px system-ui,sans-serif';
        const title = document.createElement('strong');
        title.textContent = 'Verify with ' + verifierName;
        title.style.flex = '1';
        const newTab = document.createElement('a');
        newTab.href = consentUrl;
        newTab.target = '_blank';
        newTab.rel = 'noopener';
        newTab.textContent = 'Open in new tab';
        const cancel = document.createElement('button');
        cancel.type = 'button';
        cancel.textContent = 'Cancel';
        cancel.style.cssText = 'width:auto;padding:4px 12px;cursor:pointer';
        const frame = document.createElement('iframe');
        frame.src = consentUrl;
        frame.title = 'Approve in your wallet';
        frame.style.cssText = 'flex:1;border:0;width:100%';
        bar.append(title, newTab, cancel);
        box.append(bar, frame);
        overlay.append(box);
        document.body.append(overlay);
        let resolveCancel;
        const cancelled = new Promise((resolve) => { resolveCancel = resolve; });
        const onKey = (e) => { if (e.key === 'Escape') { resolveCancel('cancelled'); } };
        cancel.addEventListener('click', () => resolveCancel('cancelled'));
        document.addEventListener('keydown', onKey);
        cancel.focus();
        return {cancelled, close: () => { document.removeEventListener('keydown', onKey); overlay.remove(); }};
    }

    badge(name, verifierName) {
        const input = this.element && this.element.querySelector('[name="' + name.replace(/"/g, '\\"') + '"]');
        const wrapper = input && (input.closest('[data-cmp-is]') || input.parentElement);
        if (!wrapper || wrapper.querySelector('.cmp-adaptiveform-verify')) {
            return;
        }
        const el = document.createElement('span');
        el.className = 'cmp-adaptiveform-verify';
        el.setAttribute('data-cmp-verify-field', name);
        el.textContent = '\u2713 Verified by ' + verifierName;
        el.style.cssText = 'display:inline-block;margin-top:4px;font-size:13px;color:#2d7d46';
        wrapper.appendChild(el);
    }

    static async csrfToken() {
        try {
            const res = await fetch(CSRF_PATH, {credentials: 'same-origin'});
            return res.ok ? (await res.json()).token : null;
        } catch (e) {
            return null;
        }
    }

    static sleep(ms) {
        return new Promise((resolve) => setTimeout(resolve, ms));
    }

    fillWithSourceTool() {
        return {
            name: 'fill_field_with_source',
            description: 'Use to fill a field AND say where the value came from (a document, the user profile, or your own suggestion). '
                + 'The source is printed in the Submission Evidence Manifest. If sources disagree, pass all candidate values; set '
                + 'chosenByPerson=true only after the person picked the value. Verified fields (properties["fd:verification"]) '
                + 'are refused: call request_verification instead.',
            annotations: {readOnlyHint: false, consequentialHint: true},
            inputSchema: {
                type: 'object',
                properties: {
                    field: {type: 'string', description: 'field name or id'},
                    value: {type: ['string', 'number', 'boolean'], description: 'value to set'},
                    origin: {type: 'string', enum: ORIGINS, description: 'where the value came from'},
                    sourceRef: {type: 'string', description: 'document name/page or profile record, e.g. "hospital-bill.pdf p1"'},
                    confidence: {type: 'number', minimum: 0, maximum: 1, description: 'extraction confidence'},
                    candidates: {type: 'array', items: {type: ['string', 'number']}, description: 'all values found when sources disagree'},
                    chosenByPerson: {type: 'boolean', description: 'true when the person chose among the candidates'}
                },
                required: ['field', 'value', 'origin']
            },
            execute: async (args) => {
                const field = args && args.field ? this.findField(args.field) : undefined;
                if (!field) {
                    return {success: false, error: `field not found: ${args && args.field}`};
                }
                if (field.properties && field.properties['fd:verification']) {
                    return {success: false, error: 'VERIFICATION_REQUIRED', field: args.field,
                        next: 'This value must come from the person\'s wallet. Call request_verification.'};
                }
                if (field.readOnly || field.enabled === false) {
                    return {success: false, error: 'FIELD_NOT_WRITABLE', field: args.field,
                        next: 'This field is read-only.'};
                }
                if (!ORIGINS.includes(args.origin)) {
                    return {success: false, error: `origin must be one of ${ORIGINS.join(', ')}`};
                }
                const entry = {origin: args.origin};
                if (typeof args.sourceRef === 'string') {
                    entry.sourceRef = args.sourceRef.slice(0, 200);
                }
                if (typeof args.confidence === 'number') {
                    entry.confidence = Math.max(0, Math.min(1, args.confidence));
                }
                if (Array.isArray(args.candidates) && args.candidates.length > 1) {
                    entry.conflict = {values: args.candidates.slice(0, MAX_CANDIDATES).map(String),
                        resolved: args.chosenByPerson === true};
                }
                this.pendingTool = entry;
                try {
                    field.value = args.value;
                } finally {
                    this.pendingTool = null;
                }
                if (!this.fields[field.name] || this.fields[field.name].origin !== args.origin) {
                    // Same value as before: no fieldChanged event, record the source anyway.
                    this.record(field.name, field.value, entry);
                }
                return {success: true, field: args.field, value: field.value, recordedOrigin: args.origin};
            }
        };
    }
}
