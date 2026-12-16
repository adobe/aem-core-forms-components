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
import {Constants} from "../src/constants";
import FormTabs from "../src/view/FormTabs";
import FormPanel from "../src/view/FormPanel";
import FormFieldBase from "../src/view/FormFieldBase";

describe.each([
    ["Tabs on Top", "tabsontop", "adaptiveFormTabs", "cmp-tabs"],
    ["Vertical Tabs", "verticaltabs", "adaptiveFormVerticalTabs", "cmp-verticaltabs"]
])("%s field focus", (title, component, is, bemBlock) => {
    let createTabs;
    let formContainer;
    let tabs;
    let fields;
    const previousFormView = window.FormView;

    beforeAll(() => {
        window.FormView = {
            Constants,
            FormTabs,
            Utils: {
                setupField: (factory) => {
                    createTabs = factory;
                }
            }
        };
        const script = component === "tabsontop" ? "tabs" : "verticaltabs";
        require(`../../ui.af.apps/src/main/content/jcr_root/apps/core/fd/components/form/${component}/v1/${component}/clientlibs/site/js/${script}`);
    });

    beforeEach(() => {
        jest.useFakeTimers();
        window.scrollTo = jest.fn();
        document.body.innerHTML = `
            <div id="tabs" class="${bemBlock}" data-cmp-is="${is}">
                <ol class="${bemBlock}__tablist">
                    <li id="step1__tab" class="${bemBlock}__tab ${bemBlock}__tab--active"
                        data-cmp-hook-${is}="tab" tabindex="0">Step 1</li>
                    <li id="step2__tab" class="${bemBlock}__tab"
                        data-cmp-hook-${is}="tab" tabindex="-1">Step 2</li>
                </ol>
                <div id="step1__tabpanel" aria-labelledby="step1__tab"
                    data-cmp-hook-${is}="tabpanel">
                    <div id="email"><input name="email"/></div>
                    <div id="name"><input name="name"/></div>
                </div>
                <div id="step2__tabpanel" aria-labelledby="step2__tab"
                    data-cmp-hook-${is}="tabpanel">
                    <div id="state"><select name="state"><option>Victoria</option></select></div>
                </div>
            </div>`;

        const email = {id: "email", fieldType: "email", visible: true, enabled: true};
        const name = {id: "name", fieldType: "text-input", visible: true, enabled: true};
        const state = {id: "state", fieldType: "drop-down", visible: true, enabled: true};
        const step1 = {id: "step1", fieldType: "panel", visible: true, enabled: true, items: [email, name]};
        const step2 = {id: "step2", fieldType: "panel", visible: true, enabled: true, items: [state]};
        const tabsModel = {id: "tabs", fieldType: "panel", items: [step1, step2]};
        tabsModel.getState = () => tabsModel;
        const models = new Map([email, name, state, step1, step2, tabsModel].map(model => [model.id, model]));
        fields = new Map();
        formContainer = {
            getModel: () => ({getElement: id => models.get(id)}),
            setFocus: id => fields.get(id).setFocus()
        };
        tabs = createTabs({element: document.getElementById("tabs"), formContainer});
        tabs.setModel(tabsModel);
        const formModel = {fieldType: "form"};
        tabs.parentView = {_model: formModel, getModel: () => formModel};
        for (const panelModel of [step1, step2]) {
            const panel = Object.assign(Object.create(FormPanel.prototype), {
                id: panelModel.id,
                _model: panelModel,
                parentView: tabs
            });
            for (const model of panelModel.items) {
                const element = document.getElementById(model.id);
                const widget = element.querySelector("input,select");
                fields.set(model.id, Object.assign(Object.create(FormFieldBase.prototype), {
                    id: model.id,
                    _model: model,
                    element,
                    widget,
                    parentView: panel,
                    getWidget: () => widget,
                    getClass: () => "adaptiveFormTextInput"
                }));
            }
        }
    });

    afterEach(() => {
        jest.clearAllTimers();
        jest.useRealTimers();
        document.body.innerHTML = "";
    });

    afterAll(() => {
        window.FormView = previousFormView;
    });

    it("settles competing cross-tab focus requests without queuing opposing first-field focus", () => {
        formContainer.setFocus("state");
        formContainer.setFocus("email");
        jest.runOnlyPendingTimers();

        expect(document.getElementById("step1__tab").getAttribute("aria-selected")).toBe("true");
        expect(document.activeElement).toBe(fields.get("email").widget);
        expect(jest.getTimerCount()).toBe(0);
    });

    it("keeps focus on the requested non-first field when revealing its tab", () => {
        formContainer.setFocus("state");
        formContainer.setFocus("name");
        jest.runOnlyPendingTimers();

        expect(document.getElementById("step1__tab").getAttribute("aria-selected")).toBe("true");
        expect(document.activeElement).toBe(fields.get("name").widget);
        expect(jest.getTimerCount()).toBe(0);
    });

    it("preserves first-field focus and stepped state for click and keyboard navigation", () => {
        formContainer.setFocus("email");
        expect(document.getElementById("step1__tab").classList.contains(`${bemBlock}__tab--stepped`)).toBe(false);

        document.getElementById("step2__tab").click();
        jest.runOnlyPendingTimers();
        expect(document.activeElement).toBe(fields.get("state").widget);
        expect(document.getElementById("step1__tab").classList.contains(`${bemBlock}__tab--stepped`)).toBe(true);

        document.getElementById("step2__tab").dispatchEvent(new KeyboardEvent("keydown", {keyCode: 37}));
        jest.runOnlyPendingTimers();
        expect(document.activeElement).toBe(fields.get("email").widget);
        expect(document.getElementById("step2__tab").classList.contains(`${bemBlock}__tab--stepped`)).toBe(true);
        expect(jest.getTimerCount()).toBe(0);
    });
});
