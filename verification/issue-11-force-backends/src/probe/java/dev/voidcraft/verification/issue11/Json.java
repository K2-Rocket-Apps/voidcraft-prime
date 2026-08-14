package dev.voidcraft.verification.issue11;

import java.util.List;
import java.util.Map;

/**
 * Minimal JSON encoder for evidence records.
 *
 * <p>Valkyrien Skies brings Jackson onto the runtime classpath, but this probe
 * deliberately does not use it: the evidence file is the artifact this issue
 * commits, and it should not be able to change shape because a transitive
 * serializer version moved. Six value kinds are all the evidence needs.</p>
 */
final class Json {

    private Json() {
    }

    static String encode(Object value) {
        StringBuilder out = new StringBuilder(256);
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeString(out, text);
        } else if (value instanceof Boolean flag) {
            out.append(flag.booleanValue());
        } else if (value instanceof Double number) {
            writeDouble(out, number.doubleValue());
        } else if (value instanceof Float number) {
            writeDouble(out, number.doubleValue());
        } else if (value instanceof Number number) {
            out.append(number);
        } else if (value instanceof Map<?, ?> map) {
            writeMap(out, map);
        } else if (value instanceof List<?> list) {
            writeList(out, list);
        } else {
            // Anything else is a bug at the call site rather than a value to
            // guess at: an unmodelled type would silently become a string whose
            // shape nothing downstream can rely on.
            throw new IllegalArgumentException("unsupported evidence value type " + value.getClass().getName());
        }
    }

    private static void writeMap(StringBuilder out, Map<?, ?> map) {
        out.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            writeString(out, String.valueOf(entry.getKey()));
            out.append(':');
            write(out, entry.getValue());
        }
        out.append('}');
    }

    private static void writeList(StringBuilder out, List<?> list) {
        out.append('[');
        for (int index = 0; index < list.size(); index++) {
            if (index > 0) {
                out.append(',');
            }
            write(out, list.get(index));
        }
        out.append(']');
    }

    private static void writeDouble(StringBuilder out, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            // JSON has no literal for these. Emitting the IEEE name as a string
            // keeps the file parseable and keeps the observation visible, which
            // matters: a NaN transform is a finding, not a value to drop.
            writeString(out, Double.toString(value));
            return;
        }
        out.append(value);
    }

    private static void writeString(StringBuilder out, String text) {
        out.append('"');
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            switch (character) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (character < 0x20) {
                        out.append(String.format("\\u%04x", (int) character));
                    } else {
                        out.append(character);
                    }
                }
            }
        }
        out.append('"');
    }
}
