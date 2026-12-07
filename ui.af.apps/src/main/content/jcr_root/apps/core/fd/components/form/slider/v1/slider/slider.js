/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
 ~ Copyright 2026 Adobe
 ~
 ~ Licensed under the Apache License, Version 2.0 (the "License");
 ~ you may not use this file except in compliance with the License.
 ~ You may obtain a copy of the License at
 ~
 ~     http://www.apache.org/licenses/LICENSE-2.0
 ~
 ~ Unless required by applicable law or agreed to in writing, software
 ~ distributed under the License is distributed on an "AS IS" BASIS,
 ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 ~ See the License for the specific language governing permissions and
 ~ limitations under the License.
 ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~*/

use(function () {

  var clientlibsArr = ['core.forms.components.base.v1.editor'];
  var labelPath = 'core/fd/components/af-commons/v1/fieldTemplates/label.html';
  var shortDescriptionPath = "core/fd/components/af-commons/v1/fieldTemplates/shortDescription.html";
  var longDescriptionPath = "core/fd/components/af-commons/v1/fieldTemplates/longDescription.html";
  var questionMarkPath = "core/fd/components/af-commons/v1/fieldTemplates/questionMark.html";
  var errorMessagePath = "core/fd/components/af-commons/v1/fieldTemplates/errorMessage.html";
  var toNumber = function (value, fallback) {
    var n = parseFloat(value);
    return isNaN(n) ? fallback : n;
  };
  var min = toNumber(properties.get('minimum'), 0);
  var max = toNumber(properties.get('maximum'), 100);
  var step = toNumber(properties.get('step'), 0);
  var range = max - min;
  var value = toNumber(properties.get('default'), min + range / 2);
  var pct = range > 0 ? Math.min(1, Math.max(0, (value - min) / range)) : 0;
  var tickCount = step > 0 ? Math.round(range / step) : 0;
  // ticks are spread evenly, so they only match the selectable stops when the range is a multiple of the step
  var showTicks = step > 0 && Math.abs(range / step - tickCount) < 1e-9 && tickCount >= 1 && tickCount <= 20;
  var trackStyle = '--cmp-slider-pct: ' + pct;
  if (showTicks) {
    trackStyle += '; --cmp-slider-ticks: ' + tickCount;
  }
  var showInput = String(properties.get('showInput')) === 'true';
  return {
    showInput: showInput,
    valueModeClass: showInput ? '' : ' cmp-adaptiveform-slider--value-always',
    trackStyle: trackStyle,
    trackTicksClass: showTicks ? ' cmp-adaptiveform-slider__track--ticks' : '',
    labelPath: labelPath,
    shortDescriptionPath: shortDescriptionPath,
    longDescriptionPath: longDescriptionPath,
    questionMarkPath: questionMarkPath,
    errorMessagePath: errorMessagePath,
    clientlibs: clientlibsArr
  }
});
