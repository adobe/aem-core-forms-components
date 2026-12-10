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
        return new SubmissionEvidence(form, formContainer.getFormElement());
    }

    constructor(form, element) {
        this.form = form;
        this.fields = {};
        this.lastDomTrusted = true;
        this.pendingTool = null;
        if (element) {
            const track = (e) => { this.lastDomTrusted = e.isTrusted; };
            element.addEventListener('input', track, true);
            element.addEventListener('change', track, true);
        }
        form.subscribe((action) => this.onFieldChanged(action.payload), 'fieldChanged');
        this.tools = () => [this.fillWithSourceTool()];
    }

    onFieldChanged(payload) {
        const state = payload && payload.field;
        const change = payload && (payload.changes || []).find((c) => c.propertyName === 'value');
        if (!state || !state.name || !change) {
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
            const next = {origin: entry.origin, firstValue: value == null ? '' : String(value), at: now};
            ['sourceRef', 'confidence', 'conflict'].forEach((k) => {
                if (entry[k] !== undefined) {
                    next[k] = entry[k];
                }
            });
            this.fields[name] = next;
        } else {
            current.at = now;
        }
        this.form.setAdditionalSubmitMetadata({fdVerification: {fields: this.fields}});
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

    fillWithSourceTool() {
        return {
            name: 'fill_field_with_source',
            description: 'Use to fill a field AND say where the value came from (a document, the user profile, or your own suggestion). '
                + 'The source is printed in the Document of Record. If sources disagree, pass all candidate values; set '
                + 'chosenByPerson=true only after the person picked the value. Read-only (verified) fields are refused: '
                + 'use the form\'s verify button instead.',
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
                        next: 'This value can only come from the verifier. Ask the person to use the form\'s verify button.'};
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
