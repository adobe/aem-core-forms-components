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
/* Tools > Cloud Services > Form Field Verification: create wizard, properties page and console actions. */
(function(window, document, $) {
    "use strict";

    var BUCKET = "/settings/cloudconfigs/fd-verification";
    var CONSOLE = "/mnt/overlay/core/fd/cloudservices/fdverification.html";
    var PAGE_RT = "core/fd/cloudservices/fdverification/page";
    var NAME_RE = /^[\w-]{1,100}$/;

    function ui() {
        return $(window).adaptTo("foundation-ui");
    }

    function url(path) {
        return Granite.HTTP.externalize(path);
    }

    function fieldValue(form, name) {
        var el = form.querySelector("[name='" + name + "']");
        return el ? String(el.value || "").trim() : "";
    }

    /** Shows the fieldset of the selected verification method and hides the other one. */
    function applyType(root) {
        var select = root.querySelector(".fdv-type-select");
        if (!select) {
            return;
        }
        var type = select.value || "openid4vp";
        root.querySelectorAll(".fdv-type-group").forEach(function(group) {
            group.hidden = group.getAttribute("data-fdv-type") !== type;
        });
    }

    function slug(text) {
        return String(text || "").toLowerCase().replace(/[^a-z0-9_-]+/g, "-").replace(/^-+|-+$/g, "").substring(0, 100);
    }

    function exists(path) {
        // Explicit Deferred: older jQuery versions keep a promise rejected even when the fail filter returns a value.
        var result = $.Deferred();
        $.ajax({ url: url(path + ".json"), type: "GET", cache: false }).then(
            function() { result.resolve(true); },
            function(xhr) {
                if (xhr.status === 404) {
                    result.resolve(false);
                } else {
                    result.reject(xhr);
                }
            });
        return result.promise();
    }

    function ensureFolder(path) {
        return exists(path).then(function(found) {
            return found ? null : $.ajax({ url: url(path), type: "POST", data: { "jcr:primaryType": "sling:Folder" } });
        });
    }

    function createConfig(form) {
        var container = (form.getAttribute("action") || "").replace(/\/+$/, "");
        var title = fieldValue(form, "./jcr:title");
        var name = fieldValue(form, "fdvName") || slug(title);
        if (!/^\/conf\/.+/.test(container)) {
            ui().alert("Cannot create configuration", "Select a configuration container below /conf first.", "error");
            return;
        }
        if (!title || !fieldValue(form, "./issuer")) {
            ui().alert("Missing information", "Title and issuer are required.", "error");
            return;
        }
        if (!NAME_RE.test(name)) {
            ui().alert("Invalid name", "Use letters, digits, - and _ only.", "error");
            return;
        }
        var settings = container + "/settings";
        var configPath = container + BUCKET + "/" + name;
        var data = new FormData(form);
        data.delete("fdvName");
        data.set("./jcr:primaryType", "cq:PageContent");
        data.set("./sling:resourceType", PAGE_RT);
        data.set("../jcr:primaryType", "cq:Page");
        if (!data.get("./type")) {
            data.set("./type", "openid4vp");
        }

        ui().wait();
        exists(configPath).then(function(found) {
            if (found) {
                return $.Deferred().reject({ message: "A configuration named \"" + name + "\" already exists here." });
            }
            return ensureFolder(settings)
                .then(function() { return ensureFolder(settings + "/cloudconfigs"); })
                .then(function() { return ensureFolder(container + BUCKET); });
        }).then(function() {
            return $.ajax({ url: url(configPath + "/jcr:content"), type: "POST", data: data,
                processData: false, contentType: false });
        }).then(function() {
            ui().clearWait();
            window.location.href = url(CONSOLE + container);
        }, function(err) {
            ui().clearWait();
            ui().alert("Could not create configuration", (err && err.message) || "The server rejected the request.", "error");
        });
    }

    $(document).on("foundation-contentloaded", function(e) {
        applyType(e.target.nodeType === 1 ? e.target : document);
    });

    $(document).on("change", ".fdv-type-select", function() {
        applyType(document);
    });

    $(document).on("submit", "#fdv-cloudconfig-create", function(e) {
        e.preventDefault();
        e.stopImmediatePropagation();
        createConfig(this);
    });

    // An empty password field means "keep the stored secret": do not post it.
    document.addEventListener("submit", function(e) {
        if (e.target && e.target.id === "fdv-properties-form") {
            e.target.querySelectorAll(".fdv-secret input[type='password']").forEach(function(input) {
                input.disabled = !input.value;
            });
        }
    }, true);

    $(window).adaptTo("foundation-registry").register("foundation.collection.action.action", {
        name: "fdv.delete",
        handler: function(name, el, config, collection, selections) {
            var paths = selections.map(function(item) {
                return item.getAttribute("data-foundation-collection-item-id");
            });
            ui().prompt("Delete configuration", "Forms that use " + paths.join(", ") +
                " will stop accepting verified values until another configuration is selected.", "warning", [
                { text: "Cancel" },
                { text: "Delete", warning: true, handler: function() {
                    $.when.apply($, paths.map(function(path) {
                        return $.ajax({ url: url(path), type: "POST", data: { ":operation": "delete" } });
                    })).then(function() {
                        $(collection).adaptTo("foundation-collection").reload();
                    }, function() {
                        ui().alert("Delete failed", "The configuration could not be deleted.", "error");
                    });
                } }
            ]);
        }
    });
})(window, document, Granite.$);
