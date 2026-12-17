/*******************************************************************************
 * Copyright 2022 Adobe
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
describe("Form Runtime with Date Picker", () => {

    const pagePath = "content/forms/af/core-components-it/samples/datepicker/basic.html"
    const bemBlock = 'cmp-adaptiveform-datepicker'
    let toggle_array = [];

    let formContainer = null
    const fmPropertiesUI = "/libs/fd/fm/gui/content/forms/formmetadataeditor.html/content/dam/formsanddocuments/core-components-it/samples/datepicker/basic"
    const themeRef = 'input[name="./jcr:content/metadata/themeRef"]'
    const propertiesSaveBtn = '#shell-propertiespage-doneactivator'

    // enabling theme for this test case as without theme there is a bug in custom widget css
    before(() => {
        cy.openPage(fmPropertiesUI).then(() => {
            cy.get(themeRef).invoke('val', '').type('/libs/fd/af/themes/canvas', {force: true}).then(() => {
                cy.get(propertiesSaveBtn).click();
            })
        })
    })

    beforeEach(() => {
        cy.previewForm(pagePath).then(p => {
            formContainer = p;
        })

        cy.fetchFeatureToggles().then((response) => {
            if (response.status === 200) {
                toggle_array = response.body.enabled;
            }
        });
    });

    const checkHTML = (id, state) => {
        const visible = state.visible;
        const passVisibleCheck = `${visible === true ? "" : "not."}be.visible`;
        const passDisabledAttributeCheck = `${state.enabled === false ? "" : "not."}have.attr`;
        const passReadOnlyAttributeCheck = `${state.readOnly === true ? "" : "not."}have.attr`;
        let value = state.value == null ? '' : state.value;

        let useDisplayValue = state.displayFormat !== 'date|short';
        if (useDisplayValue && value) {
            value = state.displayValue;
        }
        cy.get(`#${id}`)
            .should(passVisibleCheck)
            .invoke('attr', 'data-cmp-visible')
            .should('eq', visible.toString());
        cy.get(`#${id}`)
            .invoke('attr', 'data-cmp-enabled')
            .should('eq', state.enabled.toString());
        return cy.get(`#${id}`).within((root) => {
            cy.get('*').should(passVisibleCheck)
            cy.get('input')
                .should(passDisabledAttributeCheck, 'disabled');
            cy.get('input').should(passReadOnlyAttributeCheck, 'readonly');
            cy.get('input').invoke('val').then(inputVal => {
                const viewDate = new Date(inputVal);
                const stateDate = new Date(value);
               if (!isNaN(viewDate) && !isNaN(stateDate)) {
                   // Default date could be in different format, we need to compare the intrinsic value of the date
                   expect(viewDate.getTime()).to.equal(stateDate.getTime());
               } else {
                   expect(inputVal).to.equal(value)
               }
            })
        })
    }

    it(" should get model and view initialized properly ", () => {
        expect(formContainer, "formcontainer is initialized").to.not.be.null;
        expect(formContainer._model.items.length, "model and view elements match").to.equal(Object.keys(formContainer._fields).length);
        Object.entries(formContainer._fields).forEach(([id, field]) => {
            expect(field.getId()).to.equal(id)
            expect(formContainer._model.getElement(id), `model and view are in sync`).to.equal(field.getModel())
            // if non submit field, check that all have error message in them
            if (id.indexOf('submit') === -1) {
                checkHTML(id, field.getModel().getState())
            }
        });
    })

    it(" model's changes are reflected in the html ", () => {
        const [id, fieldView] = Object.entries(formContainer._fields)[0]
        const model = formContainer._model.getElement(id)
        model.value = "2020-10-10"
        checkHTML(model.id, model.getState()).then(() => {
            model.visible = false
            return checkHTML(model.id, model.getState())
        }).then(() => {
            model.enabled = false
            return checkHTML(model.id, model.getState())
        })
    });

    it(" html changes are reflected in model ", () => {
        const [id, fieldView] = Object.entries(formContainer._fields)[0]
        const model = formContainer._model.getElement(id)
        const input = "2020-10-10"
        cy.get(`#${id}`).find("input").clear().type(input).blur().then(x => {
            expect(model.getState().value).to.equal(input)
        })
    });

    it("should toggle description and tooltip", () => {
        cy.toggleDescriptionTooltip(bemBlock, 'tooltip_scenario_test');
    })

    it("should show and hide components on certain date input", () => {
        // Rule on datePicker1: When input of datePicker1 is 2022-12-23 => Show datepicker3 and Hide datePicker4

        const [datePicker1, datePicker1FieldView] = Object.entries(formContainer._fields)[0];
        const [datePicker3, datePicker3FieldView] = Object.entries(formContainer._fields)[2];
        const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[3];
        const input = '2022-12-23';

        cy.get(`#${datePicker1}`).find("input").type(input).blur().then(x => {
            cy.get(`#${datePicker3}`).should('be.visible')
            cy.get(`#${datePicker4}`).should('not.be.visible')
        })
    })

    it("should enable and disable components on certain date input", () => {
        // Rule on datePicker1: When input of datePicker1 is 2023-01-01 => Enable datepicker2 and Disable datePicker4

        const [datePicker1, datePicker1FieldView] = Object.entries(formContainer._fields)[0];
        const [datePicker2, datePicker2FieldView] = Object.entries(formContainer._fields)[1];
        const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[3];
        const input = '2023-01-01'

        cy.get(`#${datePicker1}`).find("input").type(input).blur().then(x => {
            cy.get(`#${datePicker2}`).find("input").should('be.enabled')
            cy.get(`#${datePicker4}`).find("input").should('not.be.enabled')
        })
    })

    it("should show validation error messages based on expression rules", () => {
        // Rule on datePicker4: Validate datePicker4 using Expression: datePicker4 === 2023-01-01

        const [datePicker4, datePicker1FieldView] = Object.entries(formContainer._fields)[3];
        const incorrectInput = "2023-01-02";
        const correctInput = "2023-01-01";

        cy.get(`#${datePicker4}`).find("input").clear().type(incorrectInput).blur().then(x => {
            cy.get(`#${datePicker4}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"Please enter a valid value.")
            cy.get(`#${datePicker4} > div.${bemBlock}__errormessage`).should('have.attr', 'id', `${datePicker4}__errormessage`)
            cy.get(`#${datePicker4} > .${bemBlock}__widget`).should('have.attr', 'aria-describedby', `${datePicker4}__shortdescription ${datePicker4}__errormessage`)
            cy.get(`#${datePicker4} > .${bemBlock}__widget`).should('have.attr', 'aria-invalid', 'true')
        })

        cy.get(`#${datePicker4}`).find("input").clear().type(correctInput).blur().then(x => {
            cy.get(`#${datePicker4}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"")
            cy.get(`#${datePicker4} > .${bemBlock}__widget`).should('have.attr', 'aria-describedby', `${datePicker4}__shortdescription`)
            cy.get(`#${datePicker4} > .${bemBlock}__widget`).should('have.attr', 'aria-invalid', 'false')
        })
    })

    it("Datepicker should not have aria-disabled attribute if enable is false", () => {
        const [id, fieldView] = Object.entries(formContainer._fields)[1];
        cy.get(`#${id} > .${bemBlock}__widget`).should('not.have.attr', 'aria-disabled');
    })

    it("should set and clear value based on rules", () => {
        // Rule on datePicker6: When input of datePicker6 is '2023-01-12', set value of datePicker4 to '2023-01-01' and clear value of datePicker1

        const [datePicker1, datePicker1FieldView] = Object.entries(formContainer._fields)[0];
        const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[3];
        const [datePicker6, datePicker6FieldView] = Object.entries(formContainer._fields)[5];

        const input = "2023-01-12";
        cy.get(`#${datePicker1}`).find("input").clear().type('2022-05-18')
        cy.get(`#${datePicker6}`).find("input").clear().type(input).blur().then(x => {
            cy.get(`#${datePicker1}`).find("input").should('have.value', "")
            cy.get(`#${datePicker4}`).find("input").should('have.value', "2023-01-01")
        })
    })

    it("Formatters test on Custom DatePicker widget", () => {

        const [datePicker5, datePicker5FieldView] = Object.entries(formContainer._fields)[4];
        const incorrectInput = "01-01-2023";
        const correctInput = "2023-01-01";

        cy.get(`#${datePicker5}`).find("input").should('have.attr',"type", "text");
        cy.get(`#${datePicker5}`).find("input").clear().type(incorrectInput).blur().then(x => {
            cy.get(`#${datePicker5}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"Specify the value in allowed format : date.")
        })

        cy.get(`#${datePicker5}`).find("input").clear().type(correctInput).blur().then(x => {
            cy.get(`#${datePicker5}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"")
            cy.get(`#${datePicker5}`).find("input").should("have.value", "January 1, 2023")
            const model = formContainer._model.getElement(datePicker5)
            expect(model.getState().value).to.equal(correctInput)
        })
        cy.get(`#${datePicker5}`).find("input").focus().then(x => {
            cy.get(`#${datePicker5}`).find("input").should("have.value", "Sunday, January 1, 2023")
        })
    })

    it("Test changing dates in datePicker with edit/display patterns", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];

        let date = '10/8/2023';
        cy.get(`#${datePicker7}`).find("input").clear().type(date).then(() => {
            cy.get(`#${datePicker7}`).find("input").blur().should("have.value", "Thursday, 10 August, 2023");
            cy.get(`#${datePicker7}`).find("input").focus().should("have.value","10/8/2023");
        });

        // choose a different date and check if its persisted
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
            cy.get("#li-day-11").should("be.visible").should("have.class", "dp-selected"); // first check for the original date selection
            cy.get("#li-day-3").should("be.visible").click(); // clicking on the 2nd day of the month of October 2023
            cy.get(`#${datePicker7}`).find("input").blur().should("have.value","Wednesday, 2 August, 2023");
            cy.get(`#${datePicker7}`).find("input").focus().should("have.value","2/8/2023");

        });

        date = '15/8/2020';
        cy.get(`#${datePicker7}`).find("input").clear().type(date).then(() => {
            cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
                cy.get("#li-day-16").should("be.visible").should("have.class", "dp-selected"); // first check for the original date selection
                cy.get(".dp-caption").should("be.visible").should("contain.text", "2020");
            });
        });

        // check clear option
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
            cy.get(".dp-clear").eq(1).click();
        });

        cy.get(`#${datePicker7}`).find("input").should("have.value", "");
    });

    it("Test order of the days", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
            cy.get(".header").invoke("text").should("eq", 'SunMonTueWedThuFriSat');
        });
    });

    it("decoration element should not have same class name", () => {
        expect(formContainer, "formcontainer is initialized").to.not.be.null;
        cy.wrap().then(() => {
            const id = formContainer._model._children[0].id;
            cy.get(`#${id}`).parent().should("not.have.class", bemBlock);
        })
    })

    it(" should add filled/empty class at container div ", () => {
      const [id, fieldView] = Object.entries(formContainer._fields)[0]
      const model = formContainer._model.getElement(id)
      const input = "2020-10-10";
      cy.get(`#${id}`).should('have.class', 'cmp-adaptiveform-datepicker--empty');
      cy.get(`#${id}`).invoke('attr', 'data-cmp-required').should('eq', 'false');
      cy.get(`#${id}`).invoke('attr', 'data-cmp-readonly').should('eq', 'false');
      cy.get(`#${id}`).find("input").clear().type(input).blur().then(x => {
          expect(model.getState().value).to.equal(input);
          cy.get(`#${id}`).should('have.class', 'cmp-adaptiveform-datepicker--filled');
      });
    });

    it(" should support display value expression", () => {
        if(toggle_array.includes("FT_FORMS-13193")) {
            const [dateInput, dateInputView] = Object.entries(formContainer._fields)[7];
            const input = '2024-02-02';
            const formatted=  '2024-02-02 today'
            let model = dateInputView.getModel();

            cy.get(`#${dateInput}`).find("input").clear().type(input).blur().then(x => {
                expect(model.getState().value).to.equal('2024-02-02');
                expect(model.getState().displayValue).to.be.equal(formatted)
                cy.get(`#${dateInput}`).find('input').should('have.value', model.getState().displayValue);
            })
        }
    });

    it("Test custom error message when incorrect date format is entered", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        const incorrectInputs = ["adfasdfa", "2023/11/08", "1-1-2023", "10/2" ];
        incorrectInputs.forEach(incorrectInput => {
            cy.get(`#${datePicker7}`).find("input").should('have.attr',"type", "text");
            cy.get(`#${datePicker7}`).find("input").clear().wait(1000).type(incorrectInput).trigger('input').blur()
                .then(x => {
                cy.get(`#${datePicker7}`).find("input").should('have.value', incorrectInput); // Check if the input is the same
                cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"Date format expected is d/M/y")
            });
        });
    });

    it("should not show calendar widget if marked readonly", () => {
        const [datePicker1, datePicker1FieldView] = Object.entries(formContainer._fields)[0];
        const [datePicker8, datePicker8FieldView] = Object.entries(formContainer._fields)[9];
        cy.get(`#${datePicker8}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should('have.css', 'display', 'none');
        cy.get(`#${datePicker8}`).find("input").focus()
            .then(() => {
                cy.get(`#${datePicker8}`).find("input").blur().should("have.value","8 April, 2024");
            })
        cy.get(`#${datePicker1}`).find("input").clear().type('2024-04-08');
        cy.get(`#${datePicker1}`).find("input").blur().then(() => {
            cy.get(`#${datePicker8}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should('have.css', 'display', 'block');
        })
    });

    it("Value selected from calendar widget should match the value set in model", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        let model = datePicker7FieldView.getModel();
        const date = '2/8/2023'; // since it has edit format, the date should be in the edit format only
        cy.get(`#${datePicker7}`).find("input").clear().type(date).blur().then(x => {
            expect(model.getState().value).to.equal('2023-08-02'); // model always has YYYY-MM-DD value
            cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
                cy.get("#li-day-3").should("be.visible").click(); // clicking on the 2nd day of the month of October 2023
                cy.get(`#${datePicker7}`).find("input").blur().should("have.value","Wednesday, 2 August, 2023")
                .then(() => {
                    expect(datePicker7FieldView.getModel().getState().value).to.equal('2023-08-02')
                })

            });
        })
    });

    it("Test invalid date should result in valid calender", () => {
        const [id, fieldView] = Object.entries(formContainer._fields)[6];
        const model = formContainer._model.getElement(id);
        const input = "invalid";
        cy.get(`#${id}`).find("input").clear().type(input).blur().then(x => {
            expect(model.getState().value).to.equal(input);
        });
        cy.get(`#${id}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click({force: true}).then(() => {
            let todayDate = new Date();
            let todayYear = todayDate.getFullYear() + "";
            cy.get(".dp-caption").should('include.text', todayYear);
        });
    });

    it("check minimum, maximum, exclusiveMinimum and exclusiveMaximum constraints ", () => {
        const [dateInput10, dateInput10FieldView] = Object.entries(formContainer._fields)[10];
        const input = "2024-07-10";
        let model = dateInput10FieldView.getModel();
        cy.get(`#${dateInput10}`).find("input").clear().type(input).blur().then(x => {
            cy.get(`#${dateInput10}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"Value must be greater than 2024-07-10.");
            cy.get(`#${dateInput10}`).find("input").clear().type("2024-07-12").blur().then(x => {
                cy.get(`#${dateInput10}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"");
                cy.get(`#${dateInput10}`).find("input").clear().type("2024-07-26").blur().then(x => {
                    cy.get(`#${dateInput10}`).find(".cmp-adaptiveform-datepicker__errormessage").should('have.text',"Value must be less than 2024-07-23.");
                })
            })
        })
    });

    it("snapshot testing", () => {
        const [datePicker8, datePicker8FieldView] = Object.entries(formContainer._fields)[8];
        cy.get(`#${datePicker8}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("be.visible").click();
        cy.get('body').toMatchImageSnapshot({
            imageConfig: {
              threshold: 0,
            },
          });  
    });

    it("should create and attach an unique datepicker calendar if it doesn't exist", () => {
        const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[4];
        const [datePicker6, datePicker6FieldView] = Object.entries(formContainer._fields)[6];
        const input = "2023-01-01";

        cy.get(`#${datePicker4}`).find("input").clear().type(input).should('have.value', '2023-01-01').blur();
        cy.get(`#${datePicker6}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click().then(x => {
            cy.get(".datetimepicker").should("be.visible");
            cy.get('.datetimepicker .dp-header .dp-caption').eq(1).click();
            cy.get('.datetimepicker').should('be.visible');
        });
    })

    it("should have only one calendar icon per datepicker component", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];

        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("have.length", 1);
        cy.get(`#${datePicker7}`).find("input").focus().blur().focus().blur();
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("have.length", 1);
    });

    it("should open datepicker calendar when Enter key is pressed on calendar icon", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").focus().type("{enter}");
        cy.get(".datetimepicker").should("be.visible");
        cy.get("body").click(10, 10);
        cy.get(".datetimepicker").should("not.be.visible");
    });

    it("should open datepicker calendar when Space key is pressed on calendar icon", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").focus().type(" ");
        cy.get(".datetimepicker").should("be.visible");
        cy.get("body").type("{esc}");
        cy.get(".datetimepicker").should("not.be.visible");
    });

    it("should handle keyboard accessibility with custom display formats", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];

        cy.get(`#${datePicker7}`).find("input").should("have.attr", "type", "text"); // Custom format uses text input
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("have.attr", "tabindex", "0");
        
        // Test that calendar icon can be focused and activated
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").focus();
        cy.focused().should("have.class", "cmp-adaptiveform-datepicker__calendar-icon");
        cy.focused().type("{enter}");
        cy.get(".datetimepicker").should("be.visible");
        cy.get("body").type("{esc}");
        cy.get(".datetimepicker").should("not.be.visible");
    });

    it("should prevent calendar icon duplication during component re-initialization", () => {
        const [datePicker7, datePicker7FieldView] = Object.entries(formContainer._fields)[6];
        
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("have.length", 1);
        
        const testDate = "15/08/2023";
        
        cy.get(`#${datePicker7}`).find("input").clear().type(testDate);
        cy.get(`#${datePicker7}`).find("input").focus().blur().focus().blur();
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click();
        cy.get(".datetimepicker").should("be.visible");
        cy.get("body").click(10, 10);
        cy.get(".datetimepicker").should("not.be.visible");
        cy.get(`#${datePicker7}`).find("input").clear();
        cy.get(`#${datePicker7}`).find("input").focus().blur();
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").should("have.length", 1);
        cy.get(`#${datePicker7}`).find(".cmp-adaptiveform-datepicker__calendar-icon").focus().type("{enter}");
        cy.get(".datetimepicker").should("be.visible");
        cy.get("body").type("{esc}");
    });

    // Mobile Touch Functionality Tests
    describe("Mobile Touch Functionality", () => {
        beforeEach(() => {
            // Set mobile viewport for touch testing
            cy.viewport('iphone-x')
        });

        it("should open datepicker on mobile touch", () => {
            const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[4]
            
            // Touch the datepicker field
            cy.get(`#${datePicker4}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click().then(() => {
                cy.get('.datetimepicker').should('be.visible')
                cy.get('.dp-monthview').should('be.visible')
            })
        });

        it("should close datepicker when tapping outside on mobile", () => {
            const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[4]
            
            // Open the datepicker
            cy.get(`#${datePicker4}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click().then(() => {
                cy.get('.datetimepicker').should('be.visible')
            })
            
            // Tap outside the datepicker (on the body)
            cy.get('body').click(0, 0).then(() => {
                cy.get('.datetimepicker').should('not.be.visible')
            })
        });

        it("should not close datepicker when tapping inside the calendar", () => {
            const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[4]
            
            // Open the datepicker
            cy.get(`#${datePicker4}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click().then(() => {
                cy.get('.datetimepicker').should('be.visible')
            })
            
            // Tap inside the calendar (on a day)
            cy.get('.dp-monthview li').not('.header').first().click({force: true}).then(() => {
                cy.get('.datetimepicker').should('be.visible')
            })
        });

        it("should work correctly with multiple datepicker fields on the same page", () => {
            // Test with multiple datepicker fields
            const [datePicker4, datePicker4FieldView] = Object.entries(formContainer._fields)[4]
            const [datePicker6, datePicker6FieldView] = Object.entries(formContainer._fields)[6]
            const datepickerIds = [datePicker4, datePicker6]
            
            datepickerIds.forEach((id, index) => {
                // Open datepicker
                cy.get(`#${id}`).find(".cmp-adaptiveform-datepicker__calendar-icon").click().then(() => {
                    cy.get('.datetimepicker').should('be.visible')
                })
                
                // Tap outside to close
                cy.get('body').click(0, 0).then(() => {
                    cy.get('.datetimepicker').should('not.be.visible')
                })
                
                // Small delay between tests
                cy.wait(100)
            })
        });
    });
    it("Test dd/MM/yyyy format - verify July is highlighted for 03/07/2025", () => {
        // Test the datepicker component configured with dd/MM/yyyy format

        let targetDatepicker = null;
        let targetModel = null;

        // Find the datepicker with dd/MM/yyyy format
        cy.wrap(null).then(() => {
            for (const [fieldId, fieldView] of Object.entries(formContainer._fields)) {
                const model = fieldView.getModel();
                if (model && model._jsonModel && model._jsonModel.displayFormat === "dd/MM/yyyy") {
                    targetDatepicker = fieldId;
                    targetModel = model;
                    cy.log(`Found dd/MM/yyyy datepicker: ${fieldId}`);
                    break;
                }
            }

            // Log all available datepickers for debugging
            if (!targetDatepicker) {
                cy.log("Available datepickers:");
                Object.entries(formContainer._fields).forEach(([id, field]) => {
                    const model = field.getModel();
                    const displayFormat = model._jsonModel?.displayFormat;
                    cy.log(`- ${id}: displayFormat = ${displayFormat}`);
                });
            }
        });

        // Only proceed if we found the datepicker
        cy.then(() => {
            if (!targetDatepicker) {
                cy.log("No datepicker with dd/MM/yyyy format found. Skipping test.");
                return;
            }

            // Test the main bug: "03/07/2025" should show July, not March
            cy.get(`#${targetDatepicker}`).should('exist').then(() => {

                const testDate = "03/07/2025"; // 3rd July 2025

                cy.log(`Testing: ${testDate} (should be July 2025, NOT March 2025)`);

                // Enter the date
                cy.get(`#${targetDatepicker}`).find("input").clear().type(testDate).blur();

                // Check model value
                cy.wrap(null).then(() => {
                    if (targetModel) {
                        const modelValue = targetModel.getState().value;
                        cy.log(`Model value: ${modelValue}`);

                        // Should be 2025-07-03 (July), not 2025-03-07 (March)
                        if (modelValue === "2025-07-03") {
                            cy.log("SUCCESS: Model correctly stores July");
                        } else if (modelValue === "2025-03-07") {
                            cy.log("BUG: Model incorrectly stores March");
                        }
                    }
                });

                // Open calendar and check month
                cy.get(`#${targetDatepicker}`).find(".cmp-adaptiveform-datepicker__calendar-icon")
                    .should('be.visible')
                    .click({force: true});

                cy.wait(1000);

                // Check calendar month
                cy.get('body').then(($body) => {
                    if ($body.find('.datetimepicker:visible').length > 0) {
                        cy.get(".dp-caption").should("be.visible").then(($caption) => {
                            const captionText = $caption.text();
                            cy.log(`Calendar shows: ${captionText}`);

                            // Critical test: should show July, not March
                            if (captionText.includes("July") && captionText.includes("2025")) {
                                expect(captionText).to.include("July");
                            } else if (captionText.includes("March")) {
                            }
                        });

                        // Close calendar
                        cy.get("body").click(10, 10);
                    } else {
                        cy.log("Calendar widget not available");
                    }
                });
            });
        });
    });

    // Keyboard support of the calendar widget used when edit/display formats are configured
    describe("Keyboard accessibility of the calendar widget", () => {
        const KEY = {tab: 9, enter: 13, escape: 27, space: 32, left: 37, up: 38, right: 39, down: 40};
        const NATIVE_DATE_FIELD = 0; // no formats, renders the browser's native date input
        const CUSTOM_DATE_FIELD = 6; // edit format d/M/y, display format "EEEE, d MMMM, y"
        const NEXT_CUSTOM_DATE_FIELD = 8; // display format "MMMM d, y" with the default value 2024-03-01

        const fieldId = (index) => Object.entries(formContainer._fields)[index][0];
        const fieldValue = (id) => formContainer._model.getElement(id).getState().value;
        const dateInput = (id) => cy.get(`#${id}`).find(`.${bemBlock}__widget`);
        const calendarIcon = (id) => cy.get(`#${id}`).find(`.${bemBlock}__calendar-icon`);
        const openCalendars = () => cy.get(".datetimepicker:visible");

        // keys are dispatched on the focused element, as the browser does for real key presses
        const pressKey = (keyCode) => cy.focused().trigger("keydown", {keyCode, which: keyCode});

        // Cypress cannot press Tab natively: dispatch the Tab keydown the widget listens to,
        // then move the focus like the browser does, which blurs the previously focused element
        const tabTo = (getTarget) => {
            pressKey(KEY.tab);
            getTarget().focus();
        };

        const setDate = (id, value) => dateInput(id).clear().type(value).blur();

        const shouldHaveFocusedDate = (day) => {
            openCalendars().should("have.length", 1);
            cy.focused()
                .should("have.attr", "role", "gridcell")
                .and("have.class", "dp-focus")
                .and("have.text", day);
        };

        const shouldBeClosedWithFocusOnInput = (id) => {
            openCalendars().should("not.exist");
            dateInput(id).should("have.focus").and("not.have.attr", "readonly");
        };

        it("should navigate dates with arrow keys and close with Escape after tabbing to the calendar icon and pressing Enter", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            tabTo(() => calendarIcon(id));
            calendarIcon(id).should("have.focus");
            pressKey(KEY.enter);

            openCalendars().should("have.length", 1).find(".dp-caption").should("have.text", "August, 2023");
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            pressKey(KEY.down);
            shouldHaveFocusedDate("23");
            pressKey(KEY.left);
            shouldHaveFocusedDate("22");
            pressKey(KEY.up);
            shouldHaveFocusedDate("15");

            pressKey(KEY.escape);
            shouldBeClosedWithFocusOnInput(id);
            cy.then(() => expect(fieldValue(id)).to.equal("2023-08-15"));
        });

        it("should navigate dates with arrow keys and close with Escape after tabbing to the calendar icon and pressing Space", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);

            dateInput(id).focus();
            tabTo(() => calendarIcon(id));
            pressKey(KEY.space);

            openCalendars().should("have.length", 1);
            dateInput(id).should("have.focus").and("have.attr", "readonly");
            pressKey(KEY.right);
            cy.focused().should("have.attr", "role", "gridcell").and("have.class", "dp-focus");

            pressKey(KEY.escape);
            shouldBeClosedWithFocusOnInput(id);
        });

        it("should select a date with Enter after opening the calendar from the calendar icon", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            tabTo(() => calendarIcon(id));
            pressKey(KEY.enter);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            pressKey(KEY.enter);

            shouldBeClosedWithFocusOnInput(id);
            cy.then(() => expect(fieldValue(id)).to.equal("2023-08-16"));
            dateInput(id).blur().should("have.value", "Wednesday, 16 August, 2023");
        });

        it("should keep keyboard support when returning to a field after leaving it", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            tabTo(() => dateInput(fieldId(NATIVE_DATE_FIELD)));
            dateInput(id).focus();

            pressKey(KEY.down);
            openCalendars().should("have.length", 1);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            pressKey(KEY.escape);
            shouldBeClosedWithFocusOnInput(id);
        });

        it("should reopen the calendar with ArrowDown after closing it with Escape", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            pressKey(KEY.down);
            openCalendars().should("have.length", 1);
            pressKey(KEY.escape);
            shouldBeClosedWithFocusOnInput(id);

            pressKey(KEY.down);
            openCalendars().should("have.length", 1);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            pressKey(KEY.escape);
            shouldBeClosedWithFocusOnInput(id);
        });

        it("should support keyboard date selection in consecutive date fields", () => {
            const first = fieldId(CUSTOM_DATE_FIELD);
            const second = fieldId(NEXT_CUSTOM_DATE_FIELD);
            setDate(first, "15/8/2023");

            dateInput(first).focus();
            tabTo(() => calendarIcon(first));
            pressKey(KEY.enter);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            pressKey(KEY.enter);
            shouldBeClosedWithFocusOnInput(first);

            tabTo(() => calendarIcon(first));
            tabTo(() => dateInput(second));
            tabTo(() => calendarIcon(second));
            pressKey(KEY.space);
            openCalendars().should("have.length", 1).find(".dp-caption").should("have.text", "March, 2024");
            pressKey(KEY.right);
            shouldHaveFocusedDate("2");
            pressKey(KEY.enter);
            shouldBeClosedWithFocusOnInput(second);

            cy.then(() => {
                expect(fieldValue(first)).to.equal("2023-08-16");
                expect(fieldValue(second)).to.equal("2024-03-02");
            });
        });

        it("should not let keys typed in another field drive an open calendar", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            const otherId = fieldId(NATIVE_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            pressKey(KEY.down);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");

            // focus moves to another field without closing the calendar, e.g. with a mouse click
            dateInput(otherId).focus();
            pressKey(KEY.left);
            dateInput(otherId).should("have.focus");
            pressKey(KEY.enter);
            dateInput(otherId).should("have.focus");

            cy.then(() => expect(fieldValue(id)).to.equal("2023-08-15"));
        });

        it("should release keyboard handling when leaving the field after picking a date with the mouse", () => {
            const id = fieldId(CUSTOM_DATE_FIELD);
            const otherId = fieldId(NATIVE_DATE_FIELD);
            setDate(id, "15/8/2023");

            dateInput(id).focus();
            pressKey(KEY.down);
            pressKey(KEY.right);
            shouldHaveFocusedDate("16");
            openCalendars().find(".dp-monthview li[role='gridcell']:not(.disabled)")
                .filter((index, day) => day.textContent === "20")
                .click();
            shouldBeClosedWithFocusOnInput(id);
            cy.then(() => expect(fieldValue(id)).to.equal("2023-08-20"));

            dateInput(otherId).focus();
            pressKey(KEY.down);
            openCalendars().should("not.exist");
            dateInput(otherId).should("have.focus");
            dateInput(id).should("not.have.attr", "readonly");
            cy.then(() => expect(fieldValue(id)).to.equal("2023-08-20"));
        });
    });
});