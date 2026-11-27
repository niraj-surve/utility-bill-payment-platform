package com.billpay.payments.internal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A minimal one-page, text-only PDF writer, enough for a receipt without adding a PDF library.
 * <p>
 * A PDF is a list of numbered objects (catalog, page tree, page, font, content) followed by a
 * cross-reference table with the byte offset of each object. The standard Helvetica font covers
 * plain Latin text only, so the rupee sign is written as "Rs." here.
 */
final class SimplePdf {

    /** One line of text: x and y in points from the bottom-left corner of an A4 page. */
    record Line(float x, float y, float size, boolean bold, String text) {
    }

    private SimplePdf() {
    }

    static byte[] render(List<Line> lines) {
        StringBuilder content = new StringBuilder();
        for (Line line : lines) {
            content.append("BT /").append(line.bold() ? "F2" : "F1").append(' ').append(line.size()).append(" Tf ")
                    .append(line.x()).append(' ').append(line.y()).append(" Td (").append(escape(line.text())).append(") Tj ET\n");
        }
        byte[] stream = content.toString().getBytes(StandardCharsets.ISO_8859_1);

        List<String> objects = List.of(
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 6 0 R "
                        + "/Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>",
                "<< /Length " + stream.length + " >>\nstream\n" + new String(stream, StandardCharsets.ISO_8859_1) + "endstream");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(out.size());
            write(out, (i + 1) + " 0 obj\n" + objects.get(i) + "\nendobj\n");
        }
        int xref = out.size();
        StringBuilder table = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (int offset : offsets) {
            table.append(String.format("%010d 00000 n \n", offset));
        }
        write(out, table + "trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** Text inside ( ) must escape backslash and parentheses; anything outside Latin-1 becomes "?". */
    private static String escape(String text) {
        StringBuilder escaped = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '\\' || c == '(' || c == ')') {
                escaped.append('\\').append(c);
            } else if (c < 32 || c > 255) {
                escaped.append('?');
            } else {
                escaped.append(c);
            }
        }
        return escaped.toString();
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }
}
