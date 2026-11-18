package dev.voidcraft.bootstrap.config;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Strict JSON for bounded Voidcraft configuration and content files (ADR-0109 D3).
 *
 * <p>Gson's tree parser keeps the last of two equal keys, so a doubled key silently changes a file's
 * meaning; its numbers are doubles, so a fractional radius or an exponent would be quietly truncated;
 * and it has no depth limit. This reader walks Gson's streaming {@link JsonReader} in strict mode and
 * builds a plain tree of {@code Map} (insertion-ordered), {@code List}, {@code String}, {@code Long},
 * {@code Boolean} and {@link #NULL}, refusing a duplicate key, any number that is not a 64-bit
 * integer written without a fraction or exponent, nesting deeper than {@link #MAX_DEPTH}, and anything
 * after the document.
 */
public final class StrictJson {

    /** How deep a document may nest. A real content file needs four. */
    static final int MAX_DEPTH = 16;

    /** JSON {@code null}, which no field of the content schema accepts. */
    static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    private static final Pattern INTEGER = Pattern.compile("-?(0|[1-9][0-9]{0,18})");

    private StrictJson() {
    }

    /** A document that is not acceptable, with the reason. */
    public static final class FormatException extends Exception {

        private static final long serialVersionUID = 1L;

        FormatException(String message) {
            super(message);
        }

        FormatException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * @param text the document
     * @return its tree
     * @throws FormatException when the document is malformed or breaks one of the rules above
     */
    public static Object parse(String text) throws FormatException {
        return parse(text, true);
    }

    // Keep a non-integral number distinguishable from a string so schema validation can report the field's range.
    static Object parseConfig(String text) throws FormatException {
        return parse(text, false);
    }

    private static Object parse(String text, boolean integerOnly) throws FormatException {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(false);
            Object value = read(reader, 0, integerOnly);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new FormatException("there is text after the end of the document");
            }
            return value;
        } catch (FormatException refusal) {
            throw refusal;
        } catch (IOException | IllegalStateException | NumberFormatException malformed) {
            throw new FormatException("not valid JSON: " + malformed.getMessage(), malformed);
        }
    }

    /**
     * At most {@link #MAX_DEPTH} containers may be open at once, the document itself counting as the
     * first. Only a container opens a level, so a value inside the deepest one is as welcome as an empty
     * container of the same depth: a review found the old test refused the one and accepted the other.
     *
     * @param open how many containers are already open
     */
    private static void requireRoomToNest(int open) throws FormatException {
        if (open >= MAX_DEPTH) {
            throw new FormatException("nesting is deeper than " + MAX_DEPTH + " levels");
        }
    }

    private static Object read(JsonReader reader, int depth, boolean integerOnly) throws IOException, FormatException {
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                requireRoomToNest(depth);
                reader.beginObject();
                Map<String, Object> object = new LinkedHashMap<>();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    Object value = read(reader, depth + 1, integerOnly);
                    if (object.containsKey(name)) {
                        throw new FormatException("the key \"" + name + "\" appears twice in one object");
                    }
                    object.put(name, value);
                }
                reader.endObject();
                return object;
            }
            case BEGIN_ARRAY -> {
                requireRoomToNest(depth);
                reader.beginArray();
                List<Object> array = new ArrayList<>();
                while (reader.hasNext()) {
                    array.add(read(reader, depth + 1, integerOnly));
                }
                reader.endArray();
                return array;
            }
            case STRING -> {
                return reader.nextString();
            }
            case NUMBER -> {
                String literal = reader.nextString();
                if (!INTEGER.matcher(literal).matches()) {
                    if (!integerOnly) {
                        return new NonIntegerNumber();
                    }
                    throw new FormatException("a number must be an integer with no fraction or exponent: " + literal);
                }
                try {
                    return Long.parseLong(literal);
                } catch (NumberFormatException outOfRange) {
                    if (!integerOnly) {
                        return new NonIntegerNumber();
                    }
                    throw new FormatException("an integer is outside the 64-bit range: " + literal, outOfRange);
                }
            }
            case BOOLEAN -> {
                return reader.nextBoolean();
            }
            case NULL -> {
                reader.nextNull();
                return NULL;
            }
            default -> throw new FormatException("unexpected " + reader.peek());
        }
    }
    private record NonIntegerNumber() {
    }
}
