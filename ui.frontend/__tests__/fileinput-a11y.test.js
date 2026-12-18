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
import FormFileInput from "../src/view/FormFileInput";
import FormFieldBase from "../src/view/FormFieldBase";

const bemBlock = "cmp-adaptiveform-fileinput";
const id = "fileinput-1";
const shortDescriptionId = `${id}__shortdescription`;
const longDescriptionId = `${id}__longdescription`;
const errorMessageId = `${id}__errormessage`;

const attachButtonMarkup = (version) => version === "v1" || version === "v2"
    ? `<label for="${id}_widget" tabindex="0" role="button" class="${bemBlock}__widgetlabel">Choose Files</label>`
    : `<button type="button" class="${bemBlock}__widgetlabel">Choose Files</button>`;

const markup = (version, {shortDescription = true, longDescription = true} = {}) => {
    const widget = `${attachButtonMarkup(version)}
        <input class="${bemBlock}__widget" style="display:none" name="fileinput" type="file"/>`;
    const container = version === "v1"
        ? `${widget}<ul class="${bemBlock}__filelist"></ul>`
        : `<div class="${bemBlock}__container">
               <div class="${bemBlock}__dragarea">
                   <div class="${bemBlock}__icon"></div>
                   <div class="${bemBlock}__dragtext">Drag and drop files here</div>
                   ${widget}
               </div>
               <ul class="${bemBlock}__filelist"></ul>
           </div>`;
    return `
        <div class="${bemBlock}" data-cmp-is="adaptiveFormFileInput" id="${id}">
            <div class="${bemBlock}__label-container">
                <label for="${id}" class="${bemBlock}__label" role="heading">Attachments</label>
                ${longDescription ? `<button class="${bemBlock}__questionmark"></button>` : ""}
            </div>
            ${container}
            ${shortDescription ? `<div class="${bemBlock}__shortdescription" id="${shortDescriptionId}">Maximum total size: <b>22 MB</b></div>` : ""}
            ${longDescription ? `<div class="${bemBlock}__longdescription" id="${longDescriptionId}"><p>Allowed file types: pdf, jpg, png</p></div>` : ""}
            <div class="${bemBlock}__errormessage" id="${errorMessageId}"></div>
        </div>`;
};

describe.each(["v1", "v2", "v3", "v4"])("File Input %s screen reader instructions", (version) => {
    let createFileInput;
    const previousFormView = window.FormView;
    const previousGuideBridge = window.guideBridge;

    beforeAll(() => {
        window.FormView = {
            Constants,
            FormFileInput,
            Utils: {
                setupField: (factory) => {
                    createFileInput = factory;
                }
            }
        };
        window.guideBridge = {trigger: jest.fn()};
        jest.isolateModules(() => {
            require(`../../ui.af.apps/src/main/content/jcr_root/apps/core/fd/components/form/fileinput/${version}/fileinput/clientlibs/site/js/fileinputview`);
        });
    });

    afterAll(() => {
        window.FormView = previousFormView;
        window.guideBridge = previousGuideBridge;
        document.body.innerHTML = "";
    });

    const render = (options) => {
        document.body.innerHTML = markup(version, options);
        const formContainer = {
            getFormId: () => "form",
            getFormTitle: () => "form",
            getPath: () => "/content/forms/af/form",
            getModel: () => ({lang: "en"})
        };
        const fileInput = createFileInput({element: document.getElementById(id), formContainer});
        // bind the model without initializing the file input widget, which is not relevant for this test
        fileInput._model = {id, name: "fileinput", getState: () => ({})};
        fileInput.syncMarkupWithModel();
        return {
            fileInput,
            widget: document.querySelector(`.${bemBlock}__widget`),
            attachButton: document.querySelector(`.${bemBlock}__widgetlabel`)
        };
    };

    const invalidState = (validationMessage) => ({validationMessage, validity: {valid: false, valueMissing: true}});
    const validState = {validationMessage: "", validity: {valid: true}};

    it("associates the short and long description with both the attach button and the file input widget", () => {
        const {widget, attachButton} = render();
        const expected = `${longDescriptionId} ${shortDescriptionId}`;
        expect(attachButton.getAttribute("aria-describedby")).toBe(expected);
        expect(widget.getAttribute("aria-describedby")).toBe(expected);
        expect(document.getElementById(shortDescriptionId)).not.toBeNull();
        expect(document.getElementById(longDescriptionId)).not.toBeNull();
    });

    it("sets an empty aria-describedby when no description is authored, same as other fields", () => {
        const {widget, attachButton} = render({shortDescription: false, longDescription: false});
        expect(attachButton.getAttribute("aria-describedby")).toBe("");
        expect(widget.getAttribute("aria-describedby")).toBe("");
    });

    it("adds the error message to the attach button when the field becomes invalid and removes it when valid", () => {
        const {fileInput, widget, attachButton} = render();
        const withoutError = `${longDescriptionId} ${shortDescriptionId}`;

        fileInput.updateValidationMessage("Please upload a file", invalidState("Please upload a file"));
        expect(attachButton.getAttribute("aria-describedby")).toBe(`${withoutError} ${errorMessageId}`);
        expect(widget.getAttribute("aria-describedby")).toBe(`${withoutError} ${errorMessageId}`);

        fileInput.updateValidationMessage("", validState);
        expect(attachButton.getAttribute("aria-describedby")).toBe(withoutError);
        expect(widget.getAttribute("aria-describedby")).toBe(withoutError);
    });
});

describe("FormFieldBase#getAriaDescribedByElements", () => {
    it("returns only the widget by default", () => {
        const widget = document.createElement("input");
        expect(FormFieldBase.prototype.getAriaDescribedByElements.call({}, widget)).toEqual([widget]);
    });

    it("returns only the widget for a file input without an attach button", () => {
        const widget = document.createElement("input");
        const fileInput = {getAttachButtonLabel: () => null};
        expect(FormFileInput.prototype.getAriaDescribedByElements.call(fileInput, widget)).toEqual([widget]);
    });

    it("returns only the widget for a custom file input view that does not expose the attach button", () => {
        const widget = document.createElement("input");
        expect(FormFileInput.prototype.getAriaDescribedByElements.call({}, widget)).toEqual([widget]);
    });
});
