/*
 *  Copyright 2021 Adobe Systems Incorporated
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

/// <reference types="cypress" />
// ***********************************************************
// This example plugins/index.js can be used to load plugins
//
// You can change the location of this file or turn off loading
// the plugins file with the 'pluginsFile' configuration option.
//
// You can read more here:
// https://on.cypress.io/plugins-guide
// ***********************************************************

// This function is called when a project is opened or re-opened (e.g. due to
// the project's config changing)

const path = require('path');

/**
 * @type {Cypress.PluginConfig}
 */
/**
 * Makes an HTTP GET or POST to AEM using only Basic Auth (no browser session cookies).
 * Used so that the AEM Granite CSRF filter recognises the request as non-browser traffic
 * (safe user-agent path) and does not require a CSRF token.
 */
function aemHttpRequest({ baseUrl, method, path, username, password, body }) {
    return new Promise((resolve, reject) => {
        const http = require('http');
        const parsedBase = new URL(baseUrl);
        const auth = 'Basic ' + Buffer.from(`${username}:${password}`).toString('base64');
        const bodyBuffer = body ? Buffer.from(body, 'utf8') : null;
        const opts = {
            hostname: parsedBase.hostname,
            port: parseInt(parsedBase.port || '80', 10),
            path,
            method,
            headers: Object.assign(
                { Authorization: auth },
                bodyBuffer ? {
                    'Content-Type': 'application/x-www-form-urlencoded',
                    'Content-Length': bodyBuffer.length
                } : {}
            )
        };
        const req = http.request(opts, (res) => {
            let data = '';
            res.on('data', chunk => { data += chunk; });
            res.on('end', () => resolve({ status: res.statusCode, body: data, location: res.headers.location }));
        });
        req.on('error', reject);
        if (bodyBuffer) req.write(bodyBuffer);
        req.end();
    });
}

const TOGGLE_PID = 'com.adobe.granite.toggle.impl.dev.DynamicToggleProviderImpl';
const MODEL_EXPORT_POLICY_PID = 'com.adobe.cq.forms.core.components.internal.form.ModelExportExclusionPolicy';

module.exports = (on, config) => {
    let modelExportPolicyPid;

    const policyRequest = (method, suffix, body) => aemHttpRequest({
        baseUrl: config.baseUrl || 'http://localhost:4502',
        method,
        path: `${config.env['crx.contextPath'] || ''}/system/console/configMgr/${suffix}`,
        username: config.env['crx.username'] || 'admin',
        password: config.env['crx.password'] || 'admin',
        body
    });

    async function removeModelExportExclusionPolicy() {
        if (!modelExportPolicyPid) return null;
        const params = new URLSearchParams({apply: 'true', delete: 'true'});
        const result = await policyRequest('POST', modelExportPolicyPid, params.toString());
        if (result.status !== 200 || JSON.parse(result.body).status !== true) {
            throw new Error(`Deleting test export policy returned ${result.status}: ${result.body}`);
        }
        const remaining = await policyRequest('GET', `${modelExportPolicyPid}.json`);
        if (remaining.status !== 200 || JSON.parse(remaining.body).length !== 0) {
            throw new Error(`Test export policy was not removed: ${remaining.body}`);
        }
        modelExportPolicyPid = undefined;
        return null;
    }

    on('task', {
        async createModelExportExclusionPolicy(policy) {
            if (modelExportPolicyPid) throw new Error('A test export policy is already active');
            const metadata = await policyRequest('GET', `${MODEL_EXPORT_POLICY_PID}?post=true&create=1`);
            if (metadata.status !== 200) {
                throw new Error(`Reading export policy metadata returned ${metadata.status}: ${metadata.body}`);
            }
            const factory = JSON.parse(metadata.body);
            if (factory.factoryPid !== MODEL_EXPORT_POLICY_PID) {
                throw new Error('Model export exclusion factory is unavailable');
            }
            const params = new URLSearchParams({
                apply: 'true',
                action: 'ajaxConfigManager',
                factoryPid: MODEL_EXPORT_POLICY_PID,
                propertylist: 'resourceTypes,excludedProperties'
            });
            ['resourceTypes', 'excludedProperties'].forEach(property => {
                policy[property].forEach(value => params.append(property, value));
            });
            const result = await policyRequest('POST', encodeURIComponent(factory.pid), params.toString());
            if (result.status !== 302) {
                throw new Error(`Creating test export policy returned ${result.status}: ${result.body}`);
            }
            const pid = decodeURIComponent(new URL(result.location, config.baseUrl).pathname.split('/').pop());
            if (!pid.startsWith(`${MODEL_EXPORT_POLICY_PID}.`)) {
                throw new Error(`Unexpected test export policy PID: ${pid}`);
            }
            modelExportPolicyPid = pid;
            return pid;
        },
        removeModelExportExclusionPolicy,
        /**
         * Enables or disables a single feature toggle in the live AEM instance via the
         * Felix OSGi configuration servlet. Runs entirely in Node.js so no browser
         * session cookies are sent — Basic Auth alone satisfies the server.
         *
         * @param {{ action: 'enable'|'disable', toggleId: string }} params
         */
        async updateOsgiToggleConfig({ action, toggleId }) {
            const baseUrl = config.baseUrl || 'http://localhost:4502';
            const contextPath = config.env['crx.contextPath'] || '';
            const username = config.env['crx.username'] || 'admin';
            const password = config.env['crx.password'] || 'admin';
            const configPath = `${contextPath}/system/console/configMgr/${TOGGLE_PID}`;

            const { body } = await aemHttpRequest({
                baseUrl, method: 'GET', path: `${configPath}.json`, username, password
            });
            const data = JSON.parse(body);
            const current = data[0].properties.enabledToggles.values;

            let updated;
            if (action === 'enable') {
                if (current.includes(toggleId)) return `${toggleId} already enabled`;
                updated = [...current, toggleId];
            } else {
                if (!current.includes(toggleId)) return `${toggleId} already disabled`;
                updated = current.filter(t => t !== toggleId);
            }

            const params = new URLSearchParams();
            params.append('apply', 'true');
            params.append('propertylist', 'enabledToggles');
            updated.forEach(t => params.append('enabledToggles', t));

            const result = await aemHttpRequest({
                baseUrl, method: 'POST', path: configPath,
                username, password, body: params.toString()
            });
            if (result.status !== 302) {
                throw new Error(`Felix configMgr POST returned ${result.status}: ${result.body}`);
            }
            return `${action}d ${toggleId} (HTTP ${result.status})`;
        }
    });
    // `on` is used to hook into various events Cypress emits
    // `config` is the resolved Cypress config

    // Debugging: Log the values of config.fileServerFolder and config.env.specPattern
    console.log('config.fileServerFolder:', config.fileServerFolder);
    console.log('config.env.specPattern:', config.env.specPattern);

    const specPattern = config.env.specPattern;
    if (typeof specPattern !== 'string') {
        throw new TypeError('The "to" argument must be of type string. Received ' + typeof specPattern);
    }

    const fileServerFolder = config.fileServerFolder;
    if (typeof fileServerFolder !== 'string') {
        throw new TypeError('The "to" argument must be of type string. Received ' + typeof fileServerFolder);
    }

    const options = {
        outputRoot: config.projectRoot + '/target/',
        // Used to trim the base path of specs and reduce nesting in the
        // generated output directory.
        specRoot: path.relative(fileServerFolder, specPattern),
        outputTarget: {
            'cypress-logs|json': 'json'
        }
    };

    require('cypress-terminal-report/src/installLogsPrinter')(on, options);
    require('cypress-log-to-output').install(on);
    on('after:run', removeModelExportExclusionPolicy);
};