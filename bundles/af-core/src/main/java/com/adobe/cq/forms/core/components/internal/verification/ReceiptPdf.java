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
package com.adobe.cq.forms.core.components.internal.verification;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

/**
 * Renders the signed submission manifest as a small, dependency-free PDF receipt (A4, Helvetica, text only).
 * The PDF is a readable copy; the signed token printed at the end is what proves integrity.
 */
final class ReceiptPdf {

    private static final int PAGE_W = 595;
    private static final int PAGE_H = 842;
    private static final int MARGIN = 48;
    private static final int LINE = 14;
    private static final int LINES_PER_PAGE = (PAGE_H - 2 * MARGIN) / LINE;

    private static final String[][] CATEGORY_TEXT = {
        { "verified", "Verified by" }, { "prefilled", "Prefilled by organisation" },
        { "calculated", "Calculated by form" }, { "default", "Default value" },
        { "agentEntered", "Entered by AI assistant (declared)" }, { "userTyped", "Typed by user (declared)" },
        { "entered", "Entered by person or assistant" }, { "empty", "Left empty" },
        { "unverified", "Not verified" } };

    private ReceiptPdf() {}

    /** A line of text: font size, bold, x offset, text. */
    private static final class Line {
        final int size;
        final boolean bold;
        final String text;

        Line(int size, boolean bold, String text) {
            this.size = size;
            this.bold = bold;
            this.text = text;
        }
    }

    @NotNull
    static byte[] render(@NotNull Map<String, Object> signed, @NotNull String title) {
        Map<?, ?> m = signed.get("manifest") instanceof Map ? (Map<?, ?>) signed.get("manifest")
            : Collections.emptyMap();
        List<Line> lines = new ArrayList<>();
        lines.add(new Line(16, true, "Submission receipt"));
        lines.add(new Line(10, false, title));
        lines.add(new Line(10, false, "Reference: " + m.get("submissionRef") + "    Decided at: " + m.get("decidedAt")));
        lines.add(new Line(10, false, "Decision: " + m.get("decision")));
        lines.add(new Line(10, false, ""));
        lines.add(new Line(11, true, "Fields"));
        Object receipt = m.get("receipt");
        if (receipt instanceof List) {
            for (Object o : (List<?>) receipt) {
                Map<?, ?> r = (Map<?, ?>) o;
                String category = String.valueOf(r.get("category"));
                String source = categoryText(category) + ("verified".equals(category) ? " " + r.get("source") : "");
                lines.add(new Line(10, true, String.valueOf(r.get("label"))));
                lines.add(new Line(10, false, "    " + StringUtils.defaultIfEmpty(String.valueOf(r.get("value")), "-")
                    + "    [" + source + "; " + r.get("trust") + "]"));
            }
        }
        lines.add(new Line(10, false, ""));
        Object blocked = m.get("blockedAttempts");
        int blockedCount = blocked instanceof List ? ((List<?>) blocked).size() : 0;
        lines.add(new Line(11, true, "Security events"));
        lines.add(new Line(10, false, "Submit attempts refused by the guard before this submission: " + blockedCount));
        if (blocked instanceof List) {
            for (Object o : (List<?>) blocked) {
                Map<?, ?> b = (Map<?, ?>) o;
                lines.add(new Line(9, false, "    " + b.get("at") + "  " + b.get("decision") + "  " + b.get("reasons")));
            }
        }
        lines.add(new Line(10, false, ""));
        lines.add(new Line(11, true, "How to check this receipt"));
        lines.add(new Line(9, false, "Verified values are attested by the verifier's signature and checked by the server."));
        lines.add(new Line(9, false, "Other sources are observed by the server from the form definition and the submitted data."));
        lines.add(new Line(9, false, "The signed token below (ES256) proves this record was not changed. Public key:"));
        wrap(lines, String.valueOf(signed.get("publicKey")));
        lines.add(new Line(9, true, "Signed token:"));
        wrap(lines, String.valueOf(signed.get("token")));
        return pdf(lines);
    }

    private static String categoryText(String category) {
        for (String[] c : CATEGORY_TEXT) {
            if (c[0].equals(category)) {
                return c[1];
            }
        }
        return category;
    }

    private static void wrap(List<Line> lines, String text) {
        for (int i = 0; i < text.length(); i += 100) {
            lines.add(new Line(7, false, text.substring(i, Math.min(text.length(), i + 100))));
        }
    }

    private static byte[] pdf(List<Line> lines) {
        List<String> pages = new ArrayList<>();
        for (int start = 0; start < lines.size(); start += LINES_PER_PAGE) {
            StringBuilder c = new StringBuilder("BT\n");
            int y = PAGE_H - MARGIN;
            for (Line l : lines.subList(start, Math.min(lines.size(), start + LINES_PER_PAGE))) {
                c.append(l.bold ? "/F2 " : "/F1 ").append(l.size).append(" Tf 1 0 0 1 ").append(MARGIN).append(' ')
                    .append(y).append(" Tm (").append(escape(l.text)).append(") Tj\n");
                y -= LINE;
            }
            pages.add(c.append("ET\n").toString());
        }
        // objects: 1 catalog, 2 pages, 3 F1, 4 F2, then (page, content) per page
        List<String> objects = new ArrayList<>();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            kids.append(5 + 2 * i).append(" 0 R ");
        }
        objects.add("<< /Type /Catalog /Pages 2 0 R >>");
        objects.add("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        for (int i = 0; i < pages.size(); i++) {
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_W + " " + PAGE_H
                + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + (6 + 2 * i) + " 0 R >>");
            byte[] content = pages.get(i).getBytes(StandardCharsets.ISO_8859_1);
            objects.add("<< /Length " + content.length + " >>\nstream\n" + pages.get(i) + "endstream");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        write(out, "%PDF-1.4\n");
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(out.size());
            write(out, (i + 1) + " 0 obj\n" + objects.get(i) + "\nendobj\n");
        }
        int xref = out.size();
        StringBuilder x = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        offsets.forEach(o -> x.append(String.format("%010d 00000 n ", o)).append('\n'));
        x.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref)
            .append("\n%%EOF\n");
        write(out, x.toString());
        return out.toByteArray();
    }

    /** PDF string escaping; characters outside Latin-1 become '?'. */
    static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : StringUtils.defaultString(s).toCharArray()) {
            if (ch == '(' || ch == ')' || ch == '\\') {
                b.append('\\').append(ch);
            } else if (ch < 32 || ch > 255) {
                b.append(ch < 32 ? ' ' : '?');
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.ISO_8859_1);
        out.write(bytes, 0, bytes.length);
    }
}
