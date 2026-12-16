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
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

/**
 * Renders a small, dependency-free Submission Evidence Manifest PDF (A4, Helvetica): a header with the guard decision,
 * a summary of where values came from, and one row per field with its value, source and how far it can be trusted. Used
 * where the AEM DoR service is not available; in production the same evidence goes into the form's DoR.
 */
final class DorPdf {

    private static final float PAGE_W = 595;
    private static final float PAGE_H = 842;
    private static final float M = 40;
    private static final float CONTENT_W = PAGE_W - 2 * M;
    private static final float FOOTER_H = 44;

    private static final float[] NAVY = rgb(0x0F1B3D);
    private static final float[] INK = rgb(0x1A2233);
    private static final float[] MUTED = rgb(0x5A6478);
    private static final float[] LINE_C = rgb(0xE2E6EE);

    /** Column x offsets (from the left margin) and widths of the evidence table. */
    private static final float C_FIELD = 0;
    private static final float C_VALUE = 128;
    private static final float C_SOURCE = 268;
    private static final float C_TRUST = 425;
    private static final float W_FIELD = 114;
    private static final float W_VALUE = 132;
    private static final float W_SOURCE = 150;

    /** Helvetica glyph widths (1/1000 em) for characters 32..126. */
    private static final int[] HELV = { 278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722,
        667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667,
        611, 278, 278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556,
        556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584 };

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'", Locale.ENGLISH)
        .withZone(ZoneOffset.UTC);

    private DorPdf() {}

    /** How a value's origin is shown: group (for the summary), label and colour. */
    private static final class Origin {
        final String group;
        final String label;

        Origin(String group, String label) {
            this.group = group;
            this.label = label;
        }
    }

    private static final List<String> AI_ORIGINS = java.util.Arrays.asList("assistant", "documentExtraction",
        "profileLookup");

    private static String unverifiedLabel(String assurance) {
        switch (assurance) {
            case "changed":
                return "Edited after verification, not verified";
            case "expired":
                return "Verification expired, not verified";
            case "not_found":
                return "Issuer had no record, not verified";
            default:
                return "Self-entered, not verified";
        }
    }

    private static Origin origin(String category, Map<?, ?> r) {
        String src = text(r, "source");
        switch (category) {
            case "verified":
                return new Origin("verified", "Verified by " + StringUtils.defaultIfEmpty(src, "issuer"));
            case "unverified":
                if (AI_ORIGINS.contains(text(r, "reportedOrigin"))) {
                    return new Origin("ai", "Entered by AI assistant, not verified");
                }
                return new Origin("person", unverifiedLabel(text(r, "assurance")));
            case "assistant":
            case "agentEntered":
                return new Origin("ai", "Entered by AI assistant" + (src.isEmpty() ? "" : " (" + src + ")"));
            case "documentExtraction":
                return new Origin("ai", "Extracted by AI assistant from " + StringUtils.defaultIfEmpty(src, "a document"));
            case "profileLookup":
                return new Origin("ai", "AI assistant, from saved profile" + (src.isEmpty() ? "" : " (" + src + ")"));
            case "directInput":
            case "userTyped":
            case "entered":
                return new Origin("person", "Entered by applicant");
            case "ruleDerived":
            case "calculated":
                return new Origin("other", "Calculated by a form rule");
            case "prefilled":
                return new Origin("other", "Prefilled by the organisation");
            case "default":
                return new Origin("other", "Form default value");
            default:
                return new Origin("other", category);
        }
    }

    private static final String[][] REVIEW_TEXT = { { "user_reviewed_modified", "amended by applicant" },
        { "user_reviewed_no_change", "reviewed by applicant without change" },
        { "not_reviewed", "not reviewed by applicant" } };

    @NotNull
    static byte[] render(@NotNull Map<String, Object> record, @NotNull String title) {
        Map<?, ?> m = record.get("manifest") instanceof Map ? (Map<?, ?>) record.get("manifest")
            : Collections.emptyMap();
        List<?> evidence = m.get("evidence") instanceof List ? (List<?>) m.get("evidence") : Collections.emptyList();
        Map<String, Object> proofIds = new HashMap<>();
        if (m.get("verifiedFields") instanceof List) {
            for (Object o : (List<?>) m.get("verifiedFields")) {
                if (o instanceof Map && ((Map<?, ?>) o).get("evidenceRef") != null) {
                    proofIds.put(String.valueOf(((Map<?, ?>) o).get("field")), ((Map<?, ?>) o).get("evidenceRef"));
                }
            }
        }
        Doc d = new Doc(title, text(m, "submissionRef"));

        // letterhead
        Page p = d.page;
        p.text(M, PAGE_H - 46, 10, true, NAVY, "AEM Forms");
        String kind = "Submission Evidence Record";
        p.text(PAGE_W - M - width(kind, 9, false), PAGE_H - 46, 9, false, MUTED, kind);
        p.rect(M, PAGE_H - 56, CONTENT_W, 1.2f, NAVY);
        p.text(M, PAGE_H - 84, 16, true, INK, fit(title, 16, true, CONTENT_W));

        int verified = 0;
        int ai = 0;
        int person = 0;
        int other = 0;
        for (Object o : evidence) {
            Map<?, ?> r = (Map<?, ?>) o;
            String cat = text(r, "category");
            if ("empty".equals(cat)) {
                continue;
            }
            String g = origin(cat, r).group;
            verified += "verified".equals(g) ? 1 : 0;
            ai += "ai".equals(g) ? 1 : 0;
            person += "person".equals(g) ? 1 : 0;
            other += "other".equals(g) ? 1 : 0;
        }
        List<String> sources = new ArrayList<>();
        if (verified > 0) {
            sources.add(verified + " verified by issuer");
        }
        if (ai > 0) {
            sources.add(ai + " entered by AI assistant");
        }
        if (person > 0) {
            sources.add(person + " entered by applicant");
        }
        if (other > 0) {
            sources.add(other + " set by the form");
        }
        String decision = text(m, "decision");
        String status = "submitted".equals(decision) ? "Accepted"
            : "human_review".equals(decision)
                ? "Accepted, pending human review"
                : StringUtils.capitalize(decision.replace('_', ' '));
        String[][] meta = { { "Reference", text(m, "submissionRef") }, { "Status", status },
            { "Submitted", when(text(m, "decidedAt")) }, { "Field sources", String.join(", ", sources) } };
        float y = PAGE_H - 110;
        for (String[] kv : meta) {
            p.text(M, y, 9, false, MUTED, kv[0]);
            p.text(M + 90, y, 9, false, INK, fit(kv[1], 9, false, CONTENT_W - 90));
            y -= 14;
        }
        y -= 14;

        List<String> why = new ArrayList<>();
        if (m.get("reasons") instanceof List) {
            for (Object o : (List<?>) m.get("reasons")) {
                Object msg = o instanceof Map ? ((Map<?, ?>) o).get("message") : null;
                if (msg != null) {
                    why.addAll(wrap(String.valueOf(msg), 9, false, CONTENT_W));
                }
            }
        }
        if (!why.isEmpty()) {
            y = d.section(y, "Review notes", null);
            for (String l : why) {
                p.text(M, y, 9, false, INK, l);
                y -= 12;
            }
            y -= 14;
        }

        // evidence table
        y = d.section(y, "Field record", null);
        y = d.tableHeader(y);
        int row = 0;
        int empty = 0;
        for (Object o : evidence) {
            Map<?, ?> r = (Map<?, ?>) o;
            String cat = text(r, "category");
            if ("empty".equals(cat)) {
                empty++;
                continue;
            }
            Origin og = origin(cat, r);
            List<String> label = wrap(text(r, "label"), 9, false, W_FIELD);
            if (label.size() > 3) {
                label = new ArrayList<>(label.subList(0, 3));
                label.set(2, fit(label.get(2) + " ...", 9, false, W_FIELD));
            }
            String shown = "true".equals(text(r, "value")) ? "Yes"
                : "false".equals(text(r, "value")) ? "No" : StringUtils.defaultIfEmpty(text(r, "value"), "-");
            List<String> value = wrap(shown, 9, false, W_VALUE);
            List<String> source = wrap(og.label, 9, false, W_SOURCE);
            String detail = details(r, cat, proofIds.get(text(r, "field")));
            List<String> details = detail.isEmpty() ? Collections.emptyList()
                : wrap(detail, 7.5f, false, CONTENT_W - C_VALUE - 8);
            int lines = Math.max(label.size(), Math.max(value.size(), source.size()));
            float h = 10 + lines * 12 + (details.isEmpty() ? 0 : 6 + details.size() * 10);
            if (y - h < M + FOOTER_H) {
                y = d.tableHeader(d.newPage());
            }
            Page q = d.page;
            float ty = y - 15;
            for (int i = 0; i < lines; i++) {
                if (i < label.size()) {
                    q.text(M + C_FIELD, ty, 9, false, INK, label.get(i));
                }
                if (i < value.size()) {
                    q.text(M + C_VALUE, ty, 9, false, INK, value.get(i));
                }
                if (i < source.size()) {
                    q.text(M + C_SOURCE, ty, 9, false, INK, source.get(i));
                }
                ty -= 12;
            }
            String trust = trustLabel(text(r, "trust"));
            q.text(M + C_TRUST, y - 15, 9, false, trust.startsWith("Server") ? INK : MUTED, trust);
            float dy = y - 15 - lines * 12 - 2;
            for (String l : details) {
                q.text(M + C_VALUE, dy, 7.5f, false, MUTED, l);
                dy -= 10;
            }
            q.rect(M, y - h, CONTENT_W, 0.6f, LINE_C);
            y -= h;
        }
        if (empty > 0) {
            y -= 14;
            d.page.text(M, y, 8, false, MUTED, empty + (empty == 1 ? " optional field was" : " optional fields were")
                + " left blank and are not listed.");
        }

        // refused submit attempts
        List<?> blocked = m.get("blockedAttempts") instanceof List ? (List<?>) m.get("blockedAttempts")
            : Collections.emptyList();
        if (!blocked.isEmpty()) {
            y -= 10;
            if (y - 60 < M + FOOTER_H) {
                y = d.newPage();
            }
            y = d.section(y, "Earlier submission attempts declined (" + blocked.size() + ")", null);
            for (Object o : blocked) {
                Map<?, ?> b = (Map<?, ?>) o;
                List<String> l = wrap(when(text(b, "at")) + "   " + text(b, "decision").replace('_', ' ') + "   "
                    + text(b, "reasons"), 8.5f, false, CONTENT_W);
                if (y - l.size() * 12 - 6 < M + FOOTER_H) {
                    y = d.newPage();
                }
                for (String s : l) {
                    d.page.text(M, y - 6, 8.5f, false, INK, s);
                    y -= 12;
                }
                y -= 4;
            }
        }

        String[] notes = { "Notes",
            "Server-attested: checked by AEM against the issuer's signed response at the time of submission.",
            "Server-observed: taken from the submitted data. Browser-reported: recorded by the form page during "
                + "completion; supporting information, not proof." };
        y -= 24;
        if (y - 40 < M + FOOTER_H) {
            y = d.newPage();
        }
        for (int i = 0; i < notes.length; i++) {
            d.page.text(M, y, 7.5f, i == 0, MUTED, notes[i]);
            y -= 10;
        }
        return d.finish(when(text(m, "decidedAt")));
    }

    private static String details(Map<?, ?> r, String cat, Object proofId) {
        List<String> parts = new ArrayList<>();
        if ("verified".equals(cat)) {
            parts.add("Approved by applicant at issuer sign-in");
            if (!text(r, "at").isEmpty()) {
                parts.add("verified " + when(text(r, "at")));
            }
            if (proofId != null) {
                parts.add("evidence ID " + StringUtils.abbreviate(String.valueOf(proofId), 22));
            }
        }
        if (r.get("confidence") != null) {
            parts.add("confidence " + Math.round(((Number) r.get("confidence")).doubleValue() * 100) + "%");
        }
        String first = text(r, "firstValue");
        if (!first.isEmpty() && !first.equals(text(r, "value"))) {
            parts.add("originally \"" + first + "\"");
        }
        if (r.get("conflict") instanceof List) {
            List<String> vals = new ArrayList<>();
            ((List<?>) r.get("conflict")).forEach(v -> vals.add(String.valueOf(v)));
            parts.add("sources differed: " + String.join(" vs ", vals)
                + (Boolean.TRUE.equals(r.get("conflictResolved")) ? " (applicant selected)" : " (unresolved)"));
        }
        String review = text(r, "review");
        for (String[] t : REVIEW_TEXT) {
            if (t[0].equals(review)) {
                review = t[1];
            }
        }
        if (!review.isEmpty()) {
            parts.add(review);
        }
        return String.join("; ", parts);
    }

    private static String trustLabel(String trust) {
        String t = trust.toLowerCase(Locale.ENGLISH);
        return t.contains("attested") ? "Server-attested"
            : t.startsWith("server") ? "Server-observed" : "Browser-reported";
    }

    /** The document: pages plus the running footer. */
    private static final class Doc {
        final String title;
        final String ref;
        final List<Page> pages = new ArrayList<>();
        Page page;

        Doc(String title, String ref) {
            this.title = title;
            this.ref = ref;
            page = new Page();
            pages.add(page);
        }

        float newPage() {
            page = new Page();
            pages.add(page);
            page.text(M, PAGE_H - 46, 9, false, MUTED,
                fit("Submission Evidence Record - " + title + " (continued)", 9, false, CONTENT_W));
            page.rect(M, PAGE_H - 56, CONTENT_W, 0.6f, LINE_C);
            return PAGE_H - 76;
        }

        float section(float y, String heading, String sub) {
            page.text(M, y, 11, true, INK, heading);
            float ny = y - 22;
            for (String l : sub == null ? Collections.<String>emptyList() : wrap(sub, 8.5f, false, CONTENT_W)) {
                page.text(M, y - 14 - (y - 22 - ny), 8.5f, false, MUTED, l);
                ny -= 11;
            }
            return sub == null ? ny : ny - 4;
        }

        float tableHeader(float y) {
            String[] h = { "Field", "Value", "Source", "Assurance" };
            float[] x = { C_FIELD, C_VALUE, C_SOURCE, C_TRUST };
            for (int i = 0; i < h.length; i++) {
                page.text(M + x[i], y - 6, 8.5f, true, INK, h[i]);
            }
            page.rect(M, y - 12, CONTENT_W, 0.8f, INK);
            return y - 12;
        }

        byte[] finish(String generatedAt) {
            for (int i = 0; i < pages.size(); i++) {
                Page p = pages.get(i);
                p.rect(M, M + 16, CONTENT_W, 0.6f, LINE_C);
                p.text(M, M, 7.5f, false, MUTED,
                    fit("Generated by AEM Forms on " + generatedAt + "   \u00b7   Reference " + ref, 7.5f, false,
                        CONTENT_W - 70));
                String n = "Page " + (i + 1) + " of " + pages.size();
                p.text(PAGE_W - M - width(n, 7.5f, false), M, 7.5f, false, MUTED, n);
            }
            return pdf(pages, title);
        }
    }

    /** One page's content stream. */
    private static final class Page {
        final StringBuilder c = new StringBuilder();

        void rect(float x, float y, float w, float h, float[] color) {
            fill(color);
            c.append(n(x)).append(' ').append(n(y)).append(' ').append(n(w)).append(' ').append(n(h)).append(" re f\n");
        }

        void text(float x, float y, float size, boolean bold, float[] color, String s) {
            fill(color);
            c.append("BT ").append(bold ? "/F2 " : "/F1 ").append(n(size)).append(" Tf ").append(n(x)).append(' ')
                .append(n(y)).append(" Td (").append(escape(s)).append(") Tj ET\n");
        }

        private void fill(float[] color) {
            c.append(n(color[0])).append(' ').append(n(color[1])).append(' ').append(n(color[2])).append(" rg ");
        }
    }

    private static String n(float f) {
        return f == Math.round(f) ? String.valueOf(Math.round(f)) : String.format(Locale.ROOT, "%.3f", f);
    }

    private static float[] rgb(int hex) {
        return new float[] { ((hex >> 16) & 0xFF) / 255f, ((hex >> 8) & 0xFF) / 255f, (hex & 0xFF) / 255f };
    }

    static float width(String s, float size, boolean bold) {
        float w = 0;
        for (char ch : StringUtils.defaultString(s).toCharArray()) {
            w += ch >= 32 && ch <= 126 ? HELV[ch - 32] : 556;
        }
        return w * size / 1000f * (bold ? 1.1f : 1f);
    }

    /** Word-wraps to the width; words longer than a line are broken. */
    static List<String> wrap(String s, float size, boolean bold, float max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : StringUtils.defaultString(s).replaceAll("\\s+", " ").trim().split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (width(candidate, size, bold) <= max) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            if (line.length() > 0) {
                out.add(line.toString());
                line.setLength(0);
            }
            while (width(word, size, bold) > max) {
                int cut = word.length() - 1;
                while (cut > 1 && width(word.substring(0, cut), size, bold) > max) {
                    cut--;
                }
                out.add(word.substring(0, cut));
                word = word.substring(cut);
            }
            line.append(word);
        }
        if (line.length() > 0 || out.isEmpty()) {
            out.add(line.toString());
        }
        return out;
    }

    private static String fit(String s, float size, boolean bold, float max) {
        String t = StringUtils.defaultString(s);
        if (width(t, size, bold) <= max) {
            return t;
        }
        while (t.length() > 1 && width(t + "...", size, bold) > max) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "...";
    }

    private static String when(String iso) {
        try {
            return TIME.format(Instant.parse(iso));
        } catch (RuntimeException e) {
            return iso;
        }
    }

    private static String text(Map<?, ?> r, String key) {
        return r.get(key) == null ? "" : String.valueOf(r.get(key));
    }

    private static byte[] pdf(List<Page> pages, String title) {
        // objects: 1 catalog, 2 pages, 3 F1, 4 F2, 5 info, then (page, content) per page
        List<String> objects = new ArrayList<>();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            kids.append(6 + 2 * i).append(" 0 R ");
        }
        objects.add("<< /Type /Catalog /Pages 2 0 R >>");
        objects.add("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        objects.add("<< /Title (Submission Evidence Manifest - " + escape(title) + ") /Producer (AEM Forms) >>");
        for (int i = 0; i < pages.size(); i++) {
            String content = pages.get(i).c.toString();
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + n(PAGE_W) + " " + n(PAGE_H)
                + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + (7 + 2 * i) + " 0 R >>");
            objects.add("<< /Length " + content.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n" + content
                + "endstream");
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
        x.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R /Info 5 0 R >>\nstartxref\n")
            .append(xref).append("\n%%EOF\n");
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
