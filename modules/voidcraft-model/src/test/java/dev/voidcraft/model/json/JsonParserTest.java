package dev.voidcraft.model.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class JsonParserTest {

    private static final JsonParser.Limits SMALL = new JsonParser.Limits(200, 3, 4, 4, 16, 8);

    @Test
    void roundTripsEveryKindOfValue() throws Exception {
        JsonValue.Obj value = JsonValue.object()
                .put("name", "port \"P1\"\n\u00e9\ud83d\ude80")
                .put("watts", 1200)
                .put("fraction", 0.25)
                .put("live", true)
                .put("none", JsonValue.NULL)
                .put("list", JsonValue.array(List.of(JsonValue.of(1), JsonValue.of("a"), JsonValue.FALSE)))
                .build();
        String text = value.toJson();
        assertEquals(value, JsonParser.parse(text, JsonParser.Limits.DOCUMENT));
        assertEquals(text, JsonParser.parse(text, JsonParser.Limits.DOCUMENT).toJson());
    }

    @Test
    void keepsMemberOrder() throws Exception {
        JsonValue.Obj object = JsonParser.parseObject("{\"b\":1,\"a\":2,\"c\":3}", JsonParser.Limits.ARGUMENTS);
        assertEquals(List.of("b", "a", "c"), List.copyOf(object.members().keySet()));
    }

    @Test
    void readsTypedMembers() throws Exception {
        JsonValue.Obj object = JsonParser.parseObject("{\"s\":\"x\",\"n\":-1.5e2,\"b\":false}",
                JsonParser.Limits.ARGUMENTS);
        assertEquals("x", object.string("s").orElseThrow());
        assertEquals(0, new BigDecimal("-150").compareTo(object.number("n").orElseThrow()));
        assertEquals(false, object.bool("b").orElseThrow());
        assertTrue(object.string("n").isEmpty(), "a number is not a string");
    }

    @Test
    void decodesEscapesAndSurrogatePairs() throws Exception {
        JsonValue value = JsonParser.parse("\"a\\u0041\\n\\ud83d\\ude80\\/\"", JsonParser.Limits.ARGUMENTS);
        assertEquals(JsonValue.of("aA\n\ud83d\ude80/"), value);
    }

    @Test
    void acceptsEveryDoubleExponent() throws JsonParser.JsonFormatException {
        assertEquals(new JsonValue.Num(new BigDecimal("1.7976931348623157e308")),
                JsonParser.parse("1.7976931348623157e308", JsonParser.Limits.ARGUMENTS));
        assertEquals(new JsonValue.Num(new BigDecimal("4.9e-324")),
                JsonParser.parse("4.9E-324", JsonParser.Limits.ARGUMENTS));
    }

    @Test
    void refusesMalformedText() {
        List<String> bad = List.of("", " ", "{", "}", "[1,]", "{\"a\":1,}", "{\"a\" 1}", "{a:1}", "'x'",
                "01", "1.", "1e", "-", "+1", ".5", "NaN", "Infinity", "tru", "nul", "\"unterminated",
                "\"bad \\x escape\"", "\"\\u12\"", "\"\\ud83d\"", "\"\\ude80\"", "\"tab\there\"", "1 2",
                "{\"a\":1}{", "[1] x", "// c\n1", "{\"a\":1,\"a\":2}", "\u0661",
                // 11 characters that would take gigabytes to write out in plain digits (review, 2026-10-24).
                "1e999999999", "{\"n\":1E+1000}", "2e-0001");
        for (String text : bad) {
            assertThrows(JsonParser.JsonFormatException.class, () -> JsonParser.parse(text,
                    JsonParser.Limits.ARGUMENTS), () -> "accepted " + text);
        }
    }

    @Test
    void refusesEveryLimitBeforeDoingTheWork() {
        assertThrows(JsonParser.JsonFormatException.class, () -> JsonParser.parse("1".repeat(201), SMALL));
        assertThrows(JsonParser.JsonFormatException.class, () -> JsonParser.parse("[[[[1]]]]", SMALL));
        assertThrows(JsonParser.JsonFormatException.class,
                () -> JsonParser.parse("{\"a\":1,\"b\":2,\"c\":3,\"d\":4,\"e\":5}", SMALL));
        assertThrows(JsonParser.JsonFormatException.class, () -> JsonParser.parse("[1,2,3,4,5]", SMALL));
        assertThrows(JsonParser.JsonFormatException.class,
                () -> JsonParser.parse("\"" + "x".repeat(17) + "\"", SMALL));
        assertThrows(JsonParser.JsonFormatException.class, () -> JsonParser.parse("123456789", SMALL));
    }

    @Test
    void acceptsValuesExactlyAtTheLimits() throws Exception {
        JsonParser.parse("[[[1]]]", SMALL);
        JsonParser.parse("{\"a\":1,\"b\":2,\"c\":3,\"d\":4}", SMALL);
        JsonParser.parse("[1,2,3,4]", SMALL);
        JsonParser.parse("\"" + "x".repeat(16) + "\"", SMALL);
        JsonParser.parse("12345678", SMALL);
    }

    @Test
    void parseObjectRefusesOtherValues() {
        assertThrows(JsonParser.JsonFormatException.class,
                () -> JsonParser.parseObject("[1]", JsonParser.Limits.ARGUMENTS));
    }

    @Test
    void writesNonFiniteNumbersAsNull() {
        assertEquals(JsonValue.NULL, JsonValue.of(Double.NaN));
        assertEquals("{\"x\":null}", JsonValue.object().put("x", Double.POSITIVE_INFINITY).build().toJson());
    }

    @Test
    void escapesControlAndSeparatorCharacters() throws Exception {
        String text = JsonValue.of("\u0001\u2028").toJson();
        assertEquals("\"\\u0001\\u2028\"", text);
        assertEquals(JsonValue.of("\u0001\u2028"), JsonParser.parse(text, JsonParser.Limits.ARGUMENTS));
    }

    @Test
    void randomBytesNeverEscapeAsAnythingButAFormatException() {
        Random random = new Random(136);
        String alphabet = "{}[]\":,0123456789.-+eEtrufalsn \\u\n\t\u00e9\ud83d\ude80";
        for (int run = 0; run < 20_000; run++) {
            int length = random.nextInt(40);
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < length; i++) {
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            try {
                JsonValue value = JsonParser.parse(text.toString(), JsonParser.Limits.ARGUMENTS);
                assertEquals(value, JsonParser.parse(value.toJson(), JsonParser.Limits.DOCUMENT));
            } catch (JsonParser.JsonFormatException expected) {
                // refused by name: the only other permitted outcome
            }
        }
    }
}
