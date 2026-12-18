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
import FormFileInputWidgetBase from "../src/view/FormFileInputWidgetBase";
import FormFileInputWidget from "../src/view/FormFileInputWidget";

describe("file attachment extension restrictions", () => {
    const previousFormView = window.FormView;
    const previousFileInputWidget = window.FileInputWidget;
    let widget;

    beforeAll(() => {
        delete window.FileInputWidget;
        window.FormView = {FormFileInputWidget};
        require("../../ui.af.apps/src/main/content/jcr_root/apps/core/fd/components/form/fileinput/v4/fileinput/clientlibs/site/js/fileinputwidget");
    });

    afterAll(() => {
        window.FormView = previousFormView;
        window.FileInputWidget = previousFileInputWidget;
    });

    afterEach(() => {
        jest.restoreAllMocks();
    });

    describe.each(["shared", "V4"])("%s widget", (version) => {
        beforeEach(() => {
            const Widget = version === "V4" ? window.FileInputWidget : FormFileInputWidgetBase;
            widget = Object.assign(Object.create(Widget.prototype), {
                options: {
                    accept: ["*/*", ".heic", ".heif", ".ifc"],
                    maxFileSize: "2MB"
                },
                model: {value: null},
                widget: document.createElement("input"),
                fileArr: [],
                values: [],
                regexMimeTypeList: [/.*/],
                extensionToMimeTypeMap: {},
                invalidFeature: {SIZE: 1, NAME: 2, MIMETYPE: 3, SIZE_ZERO: 4},
                isMultiSelect: jest.fn(() => false),
                deleteFilesFromInputDom: jest.fn(),
                showInvalidMessage: jest.fn(() => "Unsupported file type")
            });
            jest.spyOn(window, "alert").mockImplementation(() => {});
        });

        it.each([
            ["photo.heic", ""],
            ["photo.HEIF", ""],
            ["model.ifc", ""],
            ["model.ifc", "text/plain"]
        ])("accepts allowed %s with MIME '%s' without altering the file", (name, type) => {
            const file = new File(["contents"], name, {type});
            widget.handleChange([file]);

            expect(widget.model.value).toEqual([file]);
            expect(widget.model.value[0]).toBe(file);
            expect(widget.showInvalidMessage).not.toHaveBeenCalled();
        });

        it.each([
            ["photo.jpg", "image/jpeg"],
            ["photo.jpg", ""],
            ["photo.heic.exe", ""]
        ])("rejects unlisted %s despite the MIME wildcard", (name, type) => {
            widget.handleChange([new File(["contents"], name, {type})]);

            expect(widget.model.value).toEqual([]);
            expect(widget.deleteFilesFromInputDom).toHaveBeenCalledWith([0]);
            expect(widget.showInvalidMessage).toHaveBeenCalledWith(name, 3);
        });

        it("keeps only allowed files in a multiple selection", () => {
            widget.isMultiSelect.mockReturnValue(true);
            const allowed = new File(["contents"], "photo.heic", {type: ""});
            const rejected = new File(["contents"], "photo.jpg", {type: "image/jpeg"});
            widget.handleChange([allowed, rejected]);

            expect(widget.model.value).toEqual([allowed]);
            expect(widget.deleteFilesFromInputDom).toHaveBeenCalledWith([1]);
        });

        it("preserves MIME-only acceptance and rejects unknown MIME", () => {
            widget.options.accept = ["image/*"];
            widget.regexMimeTypeList = [/image\/.*/];
            const allowed = new File(["contents"], "photo.jpg", {type: "image/jpeg"});
            widget.handleChange([allowed]);
            expect(widget.model.value).toEqual([allowed]);

            widget.handleChange([new File(["contents"], "photo.heic", {type: ""})]);
            expect(widget.showInvalidMessage).toHaveBeenCalledWith("photo.heic", 3);
        });
    });
});
