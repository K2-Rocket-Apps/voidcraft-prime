package dev.voidcraft.model.json;

import java.util.Iterator;
import java.util.Map;

/** Writes a {@link JsonValue} as compact JSON text that {@link JsonParser} reads back to an equal value. */
public final class JsonWriter {

    private JsonWriter() {
    }

    /**
     * Writes a value.
     *
     * @param value the value
     * @return its compact JSON text
     */
    public static String write(JsonValue value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(JsonValue value, StringBuilder out) {
        if (value instanceof JsonValue.Obj object) {
            out.append('{');
            Iterator<Map.Entry<String, JsonValue>> members = object.members().entrySet().iterator();
            while (members.hasNext()) {
                Map.Entry<String, JsonValue> member = members.next();
                quote(member.getKey(), out);
                out.append(':');
                write(member.getValue(), out);
                if (members.hasNext()) {
                    out.append(',');
                }
            }
            out.append('}');
        } else if (value instanceof JsonValue.Arr array) {
            out.append('[');
            for (int i = 0; i < array.values().size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                write(array.values().get(i), out);
            }
            out.append(']');
        } else if (value instanceof JsonValue.Str string) {
            quote(string.value(), out);
        } else if (value instanceof JsonValue.Num number) {
            out.append(number.value().toString());
        } else if (value instanceof JsonValue.Bool bool) {
            out.append(bool.value());
        } else {
            out.append("null");
        }
    }

    /**
     * Quotes one string as a JSON string literal.
     *
     * @param text the text
     * @param out where the literal is appended
     */
    public static void quote(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
