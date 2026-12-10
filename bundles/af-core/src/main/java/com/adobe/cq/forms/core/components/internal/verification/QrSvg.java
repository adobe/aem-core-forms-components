/*~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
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
 ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~*/
package com.adobe.cq.forms.core.components.internal.verification;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;

/**
 * Renders a QR code as inline SVG. ZXing is imported optionally (AEM ships it), so callers get null when it is missing.
 */
final class QrSvg {

    private static final int QUIET_ZONE = 4;

    private QrSvg() {}

    // AEM exports an older ZXing where encode(String, level, QRCode) fills the given QRCode; ZXing 3.x returns it instead.
    private static QRCode encode(String text) throws Exception {
        try {
            return (QRCode) Encoder.class.getMethod("encode", String.class, ErrorCorrectionLevel.class).invoke(null, text,
                ErrorCorrectionLevel.L);
        } catch (NoSuchMethodException e) {
            QRCode qr = QRCode.class.getConstructor().newInstance();
            Encoder.class.getMethod("encode", String.class, ErrorCorrectionLevel.class, QRCode.class).invoke(null, text,
                ErrorCorrectionLevel.L, qr);
            return qr;
        }
    }

    @Nullable
    static String svg(@NotNull String text) {
        try {
            return render(text);
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private static String render(String text) throws Exception {
        ByteMatrix m = encode(text).getMatrix();
        int size = m.getWidth() + 2 * QUIET_ZONE;
        StringBuilder path = new StringBuilder();
        for (int y = 0; y < m.getHeight(); y++) {
            for (int x = 0; x < m.getWidth(); x++) {
                if (m.get(x, y) == 1) {
                    path.append('M').append(x + QUIET_ZONE).append(' ').append(y + QUIET_ZONE).append("h1v1h-1z");
                }
            }
        }
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + size + " " + size
            + "\" width=\"260\" height=\"260\" shape-rendering=\"crispEdges\" role=\"img\" aria-label=\"QR code\">"
            + "<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path d=\"" + path + "\"/></svg>";
    }
}
