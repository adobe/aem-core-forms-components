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
        this.form.setAdditionalSubmitMetadata({fdVerification: {fields: this.fields}});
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
            description: 'Use when fields have properties["fd:verification"] (read-only, filled only by the verifier). '
                + 'Opens the verifier sign-in in this tab; values already filled are kept. Tell the person to sign in '
                + 'and approve: the form comes back with those fields filled, then continue and submit.',
            annotations: {readOnlyHint: false, consequentialHint: true},
            inputSchema: {
                type: 'object',
                properties: {field: {type: 'string', description: 'optional; one approval fills every verified field'}}
            },
            execute: async () => {
                const pending = [];
                this.form.visit((f) => {
                    if (f.properties && f.properties['fd:verification'] && SubmissionEvidence.text(f.value) === '') {
                        pending.push(f.name);
                    }
                });
                if (pending.length === 0) {
                    return {success: true, status: 'verified', next: 'Verified fields are filled. Continue and submit.'};
                }
                // Return to this page: the exported URL may point at the form JSON request instead.
                const url = new URL(service.authorizeUrl, window.location.href);
                const query = new URLSearchParams(window.location.search);
                query.delete('fdv');
                url.searchParams.set('return', window.location.pathname + (query.toString() ? '?' + query : ''));
                const approvalUrl = url.href;
                // Works whatever the page shows (button, link or nothing): keep the filled values, then open sign-in.
                this.saveDraft();
                setTimeout(() => window.location.assign(approvalUrl), 300);
                return {success: true, status: 'sign_in_opening', verifier: service.verifierName,
                    next: 'This tab is now opening the ' + service.verifierName + ' sign-in page; do not send a link. '
                        + 'Tell the person to sign in and approve there. The form then reloads with the verified fields '
                        + 'filled; call get_form_summary and continue.',
                    fallbackUrl: approvalUrl};
            }
        };
    }

    /** Same storage contract as the container's verification script, which restores the values on return. */
    saveDraft() {
        const draft = {};
        this.form.visit((f) => {
            const value = f.value;
            if (!f.isContainer && f.fieldType !== 'button' && f.fieldType !== 'plain-text' && !f.readOnly
                && !(f.properties && f.properties['fd:verification']) && SubmissionEvidence.text(value) !== '') {
                draft[f.qualifiedName] = value;
            }
        });
        try {
            const path = this.element ? this.element.getAttribute('data-cmp-path') : '';
            sessionStorage.setItem('fdv-draft:' + path, JSON.stringify(draft));
        } catch (e) {
            // storage unavailable: the person re-enters the values
        }
    }

    fillWithSourceTool() {
        return {
            name: 'fill_field_with_source',
            description: 'Use to fill a field AND say where the value came from (a document, the user profile, or your own suggestion). '
                + 'The source is printed in the Submission Evidence Manifest. If sources disagree, pass all candidate values; set '
                + 'chosenByPerson=true only after the person picked the value. Read-only (verified) fields are refused: '
                + 'call request_verification instead.',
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
                if (field.readOnly || field.enabled === false) {
                    return {success: false, error: 'FIELD_NOT_WRITABLE', field: args.field,
                        next: 'This value can only come from the verifier. Call request_verification.'};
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
