package dev.voidcraft.buildtools.smoke;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict reader for the JSON subset the Issue #5 evidence files are written in.
 *
 * <p>Build tooling in this repository depends on the JDK alone (see
 * {@code build-tools/build.gradle}), and the evidence format is deliberately
 * narrow: objects, arrays, strings, doubles, booleans, and null. A parser that
 * fits in one file is a smaller commitment than a JSON library on the build
 * classpath, and being strict is the point — a record this cannot read is a
 * record the checker must not silently skip.</p>
 *
 * <p>Numbers are all read as {@code double}. Ship ids are longs in Valkyrien
 * Skies, and every id this project has observed is a small integer, far inside
 * the range a double represents exactly. {@link #asLong} rejects a value that is
 * not integral, which catches a truncated or malformed id — but it cannot catch
 * an id above 2^53, because such a value is already rounded to an integral
 * double by the time this parser sees it. If Valkyrien Skies ever issues ids
 * that large, this class needs a real long path, not a tighter check.</p>
 */
public final class Json {

    /** Thrown for any input this parser will not accept in full. */
    public static final class MalformedJsonException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        MalformedJsonException(String message, int position) {
            super(message + " at offset " + position);
        }
    }

    /**
     * How deeply containers may nest.
     *
     * <p>The parser is recursive, so without a limit a deeply nested document
     * raises {@link StackOverflowError} — an {@link Error}, which callers
     * catching {@link MalformedJsonException} do not catch, so the build would
     * die instead of reporting an unreadable record. Evidence records nest four
     * deep; sixty-four is far beyond anything the probe writes and far below
     * where the stack runs out.</p>
     */
    private static final int MAXIMUM_DEPTH = 64;

    /**
     * The JSON number grammar. The scanner takes a run of plausible characters
     * and this decides whether that run was actually a number, which is what
     * rejects {@code 01}, {@code 1.}, and {@code +5} — all of which
     * {@link Double#valueOf} would otherwise accept.
     */
    private static final java.util.regex.Pattern NUMBER =
            java.util.regex.Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?");

    private final String text;
    private int cursor;
    private int depth;

    private Json(String text) {
        this.text = text;
    }

    /** Parses one complete JSON object. Trailing content is an error. */
    public static Map<String, Object> parseObject(String text) {
        Json parser = new Json(text);
        parser.skipWhitespace();
        if (parser.peek() != '{') {
            throw new MalformedJsonException("expected a JSON object", parser.cursor);
        }
        Map<String, Object> value = parser.readObject();
        parser.skipWhitespace();
        if (parser.cursor != text.length()) {
            throw new MalformedJsonException("unexpected trailing content", parser.cursor);
        }
        return value;
    }

    /**
     * Reads a value that must be a whole number, such as a ship id or a count.
     *
     * <p>See the class note on ids above 2^53: this checks integrality, not
     * round-trip fidelity.</p>
     *
     * @throws MalformedJsonException if the value is absent, not a number, or not integral
     */
    public static long asLong(Object value) {
        if (!(value instanceof Double number)) {
            throw new MalformedJsonException("expected a number, found " + describe(value), 0);
        }
        double raw = number.doubleValue();
        if (raw != Math.rint(raw) || Double.isInfinite(raw)) {
            throw new MalformedJsonException("expected a whole number, found " + raw, 0);
        }
        // A double past the long range has no fractional part either, so the
        // integrality test above waves it through and the narrowing cast then
        // saturates to Long.MAX_VALUE — a wrong, sentinel-looking id returned
        // with no exception, for exactly the corrupted input this class exists
        // to refuse.
        if (raw < -0x1p63 || raw >= 0x1p63) {
            throw new MalformedJsonException("whole number outside the long range: " + raw, 0);
        }
        return (long) raw;
    }

    /** Reads a value that must be a number. */
    public static double asDouble(Object value) {
        if (!(value instanceof Double number)) {
            throw new MalformedJsonException("expected a number, found " + describe(value), 0);
        }
        return number.doubleValue();
    }

    private static String describe(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    // -----------------------------------------------------------------------

    private void enter() {
        if (++depth > MAXIMUM_DEPTH) {
            throw new MalformedJsonException("nested deeper than " + MAXIMUM_DEPTH, cursor);
        }
    }

    private Map<String, Object> readObject() {
        enter();
        expect('{');
        Map<String, Object> object = new LinkedHashMap<>();
        skipWhitespace();
        if (peek() == '}') {
            cursor++;
            depth--;
            return object;
        }
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw new MalformedJsonException("expected a string key", cursor);
            }
            String key = readString();
            skipWhitespace();
            expect(':');
            object.put(key, readValue());
            skipWhitespace();
            char next = peek();
            cursor++;
            if (next == '}') {
                depth--;
                return object;
            }
            if (next != ',') {
                throw new MalformedJsonException("expected ',' or '}'", cursor - 1);
            }
        }
    }

    private List<Object> readArray() {
        enter();
        expect('[');
        List<Object> array = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            cursor++;
            depth--;
            return array;
        }
        while (true) {
            array.add(readValue());
            skipWhitespace();
            char next = peek();
            cursor++;
            if (next == ']') {
                depth--;
                return array;
            }
            if (next != ',') {
                throw new MalformedJsonException("expected ',' or ']'", cursor - 1);
            }
        }
    }

    private Object readValue() {
        skipWhitespace();
        char next = peek();
        switch (next) {
            case '{':
                return readObject();
            case '[':
                return readArray();
            case '"':
                return readString();
            case 't':
                readLiteral("true");
                return Boolean.TRUE;
            case 'f':
                readLiteral("false");
                return Boolean.FALSE;
            case 'n':
                readLiteral("null");
                return null;
            default:
                return readNumber();
        }
    }

    private void readLiteral(String literal) {
        if (!text.startsWith(literal, cursor)) {
            throw new MalformedJsonException("expected " + literal, cursor);
        }
        cursor += literal.length();
    }

    private Double readNumber() {
        int start = cursor;
        if (peek() == '-') {
            cursor++;
        }
        while (cursor < text.length() && isNumberCharacter(text.charAt(cursor))) {
            cursor++;
        }
        String literal = text.substring(start, cursor);
        if (!NUMBER.matcher(literal).matches()) {
            throw new MalformedJsonException("expected a number, found '" + literal + "'", start);
        }
        try {
            return Double.valueOf(literal);
        } catch (NumberFormatException notANumber) {
            throw new MalformedJsonException("expected a number, found '" + literal + "'", start);
        }
    }

    private static boolean isNumberCharacter(char character) {
        return (character >= '0' && character <= '9')
                || character == '.' || character == 'e' || character == 'E'
                || character == '+' || character == '-';
    }

    private String readString() {
        expect('"');
        StringBuilder value = new StringBuilder();
        while (true) {
            if (cursor >= text.length()) {
                throw new MalformedJsonException("unterminated string", cursor);
            }
            char character = text.charAt(cursor++);
            if (character == '"') {
                return value.toString();
            }
            if (character != '\\') {
                // RFC 8259 section 7: a control character inside a string has to
                // be escaped. A raw one here means the line was assembled by
                // something other than the probe's encoder.
                if (character < 0x20) {
                    throw new MalformedJsonException(
                            String.format("unescaped control character U+%04X in string", (int) character),
                            cursor - 1);
                }
                value.append(character);
                continue;
            }
            if (cursor >= text.length()) {
                throw new MalformedJsonException("unterminated escape", cursor);
            }
            char escape = text.charAt(cursor++);
            switch (escape) {
                case '"' -> value.append('"');
                case '\\' -> value.append('\\');
                case '/' -> value.append('/');
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'n' -> value.append('\n');
                case 'r' -> value.append('\r');
                case 't' -> value.append('\t');
                case 'u' -> value.append(readUnicodeEscape());
                default -> throw new MalformedJsonException("unsupported escape \\" + escape, cursor - 1);
            }
        }
    }

    private char readUnicodeEscape() {
        if (cursor + 4 > text.length()) {
            throw new MalformedJsonException("truncated unicode escape", cursor);
        }
        String digits = text.substring(cursor, cursor + 4);
        cursor += 4;
        try {
            return (char) Integer.parseInt(digits, 16);
        } catch (NumberFormatException notHexadecimal) {
            throw new MalformedJsonException("invalid unicode escape \\u" + digits, cursor - 4);
        }
    }

    private void expect(char expected) {
        if (peek() != expected) {
            throw new MalformedJsonException("expected '" + expected + "'", cursor);
        }
        cursor++;
    }

    private char peek() {
        if (cursor >= text.length()) {
            throw new MalformedJsonException("unexpected end of input", cursor);
        }
        return text.charAt(cursor);
    }

    private void skipWhitespace() {
        while (cursor < text.length()) {
            char character = text.charAt(cursor);
            if (character != ' ' && character != '\t' && character != '\n' && character != '\r') {
                return;
            }
            cursor++;
        }
    }
}
