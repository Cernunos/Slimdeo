// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.infrastructure.files;

import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Writes only the JSON values supplied by the shareable batch report. */
final class BatchDiagnosticJson {
    private static final HexFormat HEX = HexFormat.of();

    private BatchDiagnosticJson() { }

    static void write(BufferedWriter output, Map<String, Object> fields) throws IOException {
        writeObject(output, fields, 0);
        output.write('\n');
    }

    private static void writeValue(BufferedWriter output, Object value, int depth) throws IOException {
        switch (value) {
            case Map<?, ?> fields -> writeObject(output, fields, depth);
            case List<?> items -> writeArray(output, items, depth);
            case String text -> writeString(output, text);
            case Boolean _, Byte _, Short _, Integer _, Long _, BigInteger _, BigDecimal _ -> output.write(value.toString());
            case Float number when Float.isFinite(number) -> output.write(number.toString());
            case Double number when Double.isFinite(number) -> output.write(number.toString());
            case null -> output.write("null");
            default -> throw new IOException("Unsupported batch diagnostic value");
        }
    }

    private static void writeObject(BufferedWriter output, Map<?, ?> fields, int depth) throws IOException {
        output.write('{');
        for (var entries = fields.entrySet().iterator(); entries.hasNext();) {
            var entry = entries.next();
            if (!(entry.getKey() instanceof String name)) {
                throw new IOException("A batch diagnostic field name must be text");
            }
            indent(output, depth + 1);
            writeString(output, name);
            output.write(": ");
            writeValue(output, entry.getValue(), depth + 1);
            if (entries.hasNext()) {
                output.write(',');
            }
        }
        close(output, depth, fields.isEmpty(), '}');
    }

    private static void writeArray(BufferedWriter output, List<?> items, int depth) throws IOException {
        output.write('[');
        for (var values = items.iterator(); values.hasNext();) {
            indent(output, depth + 1);
            writeValue(output, values.next(), depth + 1);
            if (values.hasNext()) {
                output.write(',');
            }
        }
        close(output, depth, items.isEmpty(), ']');
    }

    private static void close(BufferedWriter output, int depth, boolean empty, char delimiter) throws IOException {
        if (!empty) {
            indent(output, depth);
        }
        output.write(delimiter);
    }

    private static void indent(BufferedWriter output, int depth) throws IOException {
        output.write('\n');
        output.write("  ".repeat(depth));
    }

    private static void writeString(BufferedWriter output, String text) throws IOException {
        output.write('"');
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            switch (character) {
                case '"', '\\' -> {
                    output.write('\\');
                    output.write(character);
                }
                case '\n' -> output.write("\\n");
                case '\r' -> output.write("\\r");
                case '\t' -> output.write("\\t");
                default -> writeCharacter(output, character);
            }
        }
        output.write('"');
    }

    private static void writeCharacter(BufferedWriter output, char character) throws IOException {
        if (character < ' ' || Character.isSurrogate(character)) {
            output.write("\\u");
            output.write(HEX.toHexDigits(character));
        } else {
            output.write(character);
        }
    }
}
