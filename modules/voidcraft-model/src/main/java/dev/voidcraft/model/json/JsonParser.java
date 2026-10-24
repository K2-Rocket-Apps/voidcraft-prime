package dev.voidcraft.model.json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/**
 * A strict, bounded JSON parser for text nobody vouches for: a model's tool arguments and a client's requests.
 *
 * <p>Every limit is checked before the work it bounds is done, so no input can make it allocate more than its
 * {@link Limits} allow: the text's length, the nesting depth, the members of an object, the elements of an array,
 * the length of one string and the digits of one number, whose exponent is at most {@value #MAX_EXPONENT_DIGITS}
 * digits: {@code 1e999999999} is 11 characters, and a {@link BigDecimal} that large cannot be written out in plain
 * digits without running out of memory. A duplicate object key, trailing content, a comment, a
 * leading zero, an unescaped control character and a lone surrogate are refused, not repaired, because a lenient
 * parser is an ambiguity an attacker gets to resolve.
 */
public final class JsonParser {

    /** The most digits a number's exponent may have: every {@code double} fits, at {@code e308}. */
    public static final int MAX_EXPONENT_DIGITS = 3;

    /**
     * What one parse may consume.
     *
     * @param maxChars the longest text accepted
     * @param maxDepth the deepest nesting of objects and arrays
     * @param maxMembers the most members of one object
     * @param maxElements the most elements of one array
     * @param maxStringChars the longest one string
     * @param maxNumberChars the longest one number literal
     */
    public record Limits(int maxChars, int maxDepth, int maxMembers, int maxElements, int maxStringChars,
            int maxNumberChars) {

        /** Limits for a tool call's arguments: small, shallow objects. */
        public static final Limits ARGUMENTS = new Limits(4_096, 6, 32, 64, 1_024, 32);

        /** Limits for a whole result or catalog: larger, still bounded. */
        public static final Limits DOCUMENT = new Limits(262_144, 16, 512, 2_048, 16_384, 32);

        public Limits {
            if (maxChars <= 0 || maxDepth <= 0 || maxMembers <= 0 || maxElements <= 0 || maxStringChars <= 0
                    || maxNumberChars <= 0) {
                throw new IllegalArgumentException("every JSON limit must be positive");
            }
        }
    }

    /** Why a text was refused, with the offset it was refused at. */
    public static final class JsonFormatException extends Exception {

        private static final long serialVersionUID = 1L;

        private final int offset;

        JsonFormatException(String message, int offset) {
            super(message + " at offset " + offset);
            this.offset = offset;
        }

        /**
         * Where the text was refused.
         *
         * @return the character offset
         */
        public int offset() {
            return offset;
        }
    }

    private final String text;
    private final Limits limits;
    private int position;

    private JsonParser(String text, Limits limits) {
        this.text = text;
        this.limits = limits;
    }

    /**
     * Parses one JSON value that is the whole of the text, apart from surrounding whitespace.
     *
     * @param text the text
     * @param limits what the parse may consume
     * @return the value
     * @throws JsonFormatException if the text is not one valid JSON value within the limits
     */
    public static JsonValue parse(String text, Limits limits) throws JsonFormatException {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(limits, "limits");
        if (text.length() > limits.maxChars()) {
            throw new JsonFormatException("text longer than " + limits.maxChars() + " characters", limits.maxChars());
        }
        JsonParser parser = new JsonParser(text, limits);
        parser.skipWhitespace();
        JsonValue value = parser.value(0);
        parser.skipWhitespace();
        if (parser.position != text.length()) {
            throw new JsonFormatException("trailing content", parser.position);
        }
        return value;
    }

    /**
     * Parses text that must be one JSON object.
     *
     * @param text the text
     * @param limits what the parse may consume
     * @return the object
     * @throws JsonFormatException if the text is not one JSON object within the limits
     */
    public static JsonValue.Obj parseObject(String text, Limits limits) throws JsonFormatException {
        JsonValue value = parse(text, limits);
        if (!(value instanceof JsonValue.Obj object)) {
            throw new JsonFormatException("expected an object", 0);
        }
        return object;
    }

    private JsonValue value(int depth) throws JsonFormatException {
        if (position >= text.length()) {
            throw new JsonFormatException("unexpected end of text", position);
        }
        char c = text.charAt(position);
        return switch (c) {
            case '{' -> object(depth + 1);
            case '[' -> array(depth + 1);
            case '"' -> new JsonValue.Str(string());
            case 't' -> literal("true", JsonValue.TRUE);
            case 'f' -> literal("false", JsonValue.FALSE);
            case 'n' -> literal("null", JsonValue.NULL);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) {
                    yield number();
                }
                throw new JsonFormatException("unexpected character '" + printable(c) + "'", position);
            }
        };
    }

    private JsonValue.Obj object(int depth) throws JsonFormatException {
        if (depth > limits.maxDepth()) {
            throw new JsonFormatException("nested deeper than " + limits.maxDepth(), position);
        }
        position++;
        LinkedHashMap<String, JsonValue> members = new LinkedHashMap<>();
        skipWhitespace();
        if (peek() == '}') {
            position++;
            return new JsonValue.Obj(members);
        }
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw new JsonFormatException("expected a member name", position);
            }
            int keyAt = position;
            String key = string();
            if (members.containsKey(key)) {
                throw new JsonFormatException("duplicate member \"" + key + "\"", keyAt);
            }
            if (members.size() >= limits.maxMembers()) {
                throw new JsonFormatException("more than " + limits.maxMembers() + " members", keyAt);
            }
            skipWhitespace();
            expect(':');
            skipWhitespace();
            members.put(key, value(depth));
            skipWhitespace();
            char next = peek();
            position++;
            if (next == '}') {
                return new JsonValue.Obj(members);
            }
            if (next != ',') {
                throw new JsonFormatException("expected ',' or '}'", position - 1);
            }
        }
    }

    private JsonValue.Arr array(int depth) throws JsonFormatException {
        if (depth > limits.maxDepth()) {
            throw new JsonFormatException("nested deeper than " + limits.maxDepth(), position);
        }
        position++;
        List<JsonValue> values = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            position++;
            return new JsonValue.Arr(values);
        }
        while (true) {
            if (values.size() >= limits.maxElements()) {
                throw new JsonFormatException("more than " + limits.maxElements() + " elements", position);
            }
            skipWhitespace();
            values.add(value(depth));
            skipWhitespace();
            char next = peek();
            position++;
            if (next == ']') {
                return new JsonValue.Arr(values);
            }
            if (next != ',') {
                throw new JsonFormatException("expected ',' or ']'", position - 1);
            }
        }
    }

    private String string() throws JsonFormatException {
        int start = position;
        position++;
        StringBuilder out = new StringBuilder();
        while (true) {
            if (position >= text.length()) {
                throw new JsonFormatException("unterminated string", start);
            }
            char c = text.charAt(position++);
            if (c == '"') {
                return out.toString();
            }
            if (c < 0x20) {
                throw new JsonFormatException("unescaped control character in string", position - 1);
            }
            if (c == '\\') {
                c = escape();
            }
            if (Character.isHighSurrogate(c)) {
                char low = position < text.length() ? text.charAt(position) : 0;
                if (low == '\\' && position + 1 < text.length() && text.charAt(position + 1) == 'u') {
                    position++;
                    low = escape();
                } else if (Character.isLowSurrogate(low)) {
                    position++;
                }
                if (!Character.isLowSurrogate(low)) {
                    throw new JsonFormatException("lone high surrogate", position - 1);
                }
                out.append(c).append(low);
            } else if (Character.isLowSurrogate(c)) {
                throw new JsonFormatException("lone low surrogate", position - 1);
            } else {
                out.append(c);
            }
            if (out.length() > limits.maxStringChars()) {
                throw new JsonFormatException("string longer than " + limits.maxStringChars(), start);
            }
        }
    }

    /** Reads the escape after a backslash, the backslash already consumed. */
    private char escape() throws JsonFormatException {
        if (position >= text.length()) {
            throw new JsonFormatException("unterminated escape", position);
        }
        char kind = text.charAt(position++);
        return switch (kind) {
            case '"' -> '"';
            case '\\' -> '\\';
            case '/' -> '/';
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'u' -> {
                if (position + 4 > text.length()) {
                    throw new JsonFormatException("short unicode escape", position);
                }
                int code = 0;
                for (int i = 0; i < 4; i++) {
                    int digit = Character.digit(text.charAt(position + i), 16);
                    if (digit < 0) {
                        throw new JsonFormatException("bad unicode escape", position + i);
                    }
                    code = code * 16 + digit;
                }
                position += 4;
                yield (char) code;
            }
            default -> throw new JsonFormatException("unknown escape '\\" + printable(kind) + "'", position - 1);
        };
    }

    private JsonValue.Num number() throws JsonFormatException {
        int start = position;
        if (peek() == '-') {
            position++;
        }
        if (peek() == '0') {
            position++;
            if (isAsciiDigit(peek())) {
                throw new JsonFormatException("leading zero", position);
            }
        } else if (isAsciiDigit(peek())) {
            digits();
        } else {
            throw new JsonFormatException("expected a digit", position);
        }
        if (peek() == '.') {
            position++;
            if (!isAsciiDigit(peek())) {
                throw new JsonFormatException("expected a digit after '.'", position);
            }
            digits();
        }
        if (peek() == 'e' || peek() == 'E') {
            position++;
            if (peek() == '+' || peek() == '-') {
                position++;
            }
            if (!isAsciiDigit(peek())) {
                throw new JsonFormatException("expected an exponent digit", position);
            }
            int exponent = position;
            digits();
            if (position - exponent > MAX_EXPONENT_DIGITS) {
                throw new JsonFormatException("exponent longer than " + MAX_EXPONENT_DIGITS + " digits", exponent);
            }
        }
        if (position - start > limits.maxNumberChars()) {
            throw new JsonFormatException("number longer than " + limits.maxNumberChars(), start);
        }
        return new JsonValue.Num(new BigDecimal(text.substring(start, position)));
    }

    private void digits() {
        while (isAsciiDigit(peek())) {
            position++;
        }
    }

    private JsonValue literal(String word, JsonValue value) throws JsonFormatException {
        if (!text.startsWith(word, position)) {
            throw new JsonFormatException("unexpected literal", position);
        }
        position += word.length();
        return value;
    }

    private void expect(char c) throws JsonFormatException {
        if (peek() != c) {
            throw new JsonFormatException("expected '" + c + "'", position);
        }
        position++;
    }

    private char peek() {
        return position < text.length() ? text.charAt(position) : 0;
    }

    private void skipWhitespace() {
        while (position < text.length()) {
            char c = text.charAt(position);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                return;
            }
            position++;
        }
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static String printable(char c) {
        return c < 0x20 || c > 0x7e ? String.format("\\u%04x", (int) c) : String.valueOf(c);
    }
}
