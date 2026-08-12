package dev.voidcraft.buildtools.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void parsesAFlatObject() {
        Map<String, Object> parsed = Json.parseObject("{\"a\":1,\"b\":\"two\",\"c\":true,\"d\":null}");

        assertEquals(4, parsed.size());
        assertEquals(1.0, parsed.get("a"));
        assertEquals("two", parsed.get("b"));
        assertEquals(Boolean.TRUE, parsed.get("c"));
        assertNull(parsed.get("d"));
    }

    @Test
    void preservesKeyOrder() {
        Map<String, Object> parsed = Json.parseObject("{\"z\":1,\"a\":2,\"m\":3}");

        assertEquals(List.of("z", "a", "m"), List.copyOf(parsed.keySet()));
    }

    @Test
    void parsesNestedObjectsAndArrays() {
        Map<String, Object> parsed = Json.parseObject(
                "{\"ships\":[{\"shipId\":7,\"pos\":[1.5,-2.25,3.0]}],\"count\":1}");

        List<?> ships = (List<?>) parsed.get("ships");
        assertEquals(1, ships.size());
        Map<?, ?> ship = (Map<?, ?>) ships.get(0);
        assertEquals(7.0, ship.get("shipId"));
        assertEquals(List.of(1.5, -2.25, 3.0), ship.get("pos"));
    }

    @Test
    void parsesEmptyContainers() {
        Map<String, Object> parsed = Json.parseObject("{\"a\":{},\"b\":[]}");

        assertTrue(((Map<?, ?>) parsed.get("a")).isEmpty());
        assertTrue(((List<?>) parsed.get("b")).isEmpty());
    }

    @Test
    void decodesStringEscapes() {
        Map<String, Object> parsed = Json.parseObject(
                "{\"s\":\"a\\\"b\\\\c\\nd\\te\\u0041f\\r\\b\\f\\/g\"}");

        assertEquals("a\"b\\c\nd\te" + "A" + "f\r\b\f/g", parsed.get("s"));
    }

    @Test
    void parsesExponentAndNegativeNumbers() {
        Map<String, Object> parsed = Json.parseObject("{\"a\":-1.5e3,\"b\":2E-2,\"c\":0}");

        assertEquals(-1500.0, parsed.get("a"));
        assertEquals(0.02, parsed.get("b"));
        assertEquals(0.0, parsed.get("c"));
    }

    @Test
    void ignoresInsignificantWhitespace() {
        Map<String, Object> parsed = Json.parseObject("  { \"a\" : [ 1 , 2 ] }  ");

        assertEquals(List.of(1.0, 2.0), parsed.get("a"));
    }

    @Test
    void rejectsTrailingContent() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":1} garbage"));
    }

    @Test
    void rejectsATruncatedObject() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":1"));
    }

    @Test
    void rejectsAnUnterminatedString() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":\"oops}"));
    }

    @Test
    void rejectsAnUnknownLiteral() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":yes}"));
    }

    @Test
    void rejectsABadEscape() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":\"\\q\"}"));
    }

    @Test
    void rejectsATopLevelValueThatIsNotAnObject() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("[1,2]"));
    }

    @Test
    void rejectsAMissingColon() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\" 1}"));
    }

    @Test
    void rejectsANonStringKey() {
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{1:2}"));
    }

    @Test
    void rejectsNumbersOnlyDoubleValueOfWouldAccept() {
        // Double.valueOf takes all three; JSON does not, and a parser that
        // silently normalised them would be reading a format nothing writes.
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":01}"));
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":1.}"));
        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject("{\"a\":+5}"));
    }

    @Test
    void acceptsEveryNumericShapeTheProbeWrites() {
        // Java's Double.toString output, which is what the probe emits.
        Map<String, Object> parsed = Json.parseObject(
                "{\"a\":-0.0,\"b\":1.0E10,\"c\":4.9E-324,\"d\":1786518802216,\"e\":-7}");

        assertEquals(-0.0, parsed.get("a"));
        assertEquals(1.0E10, parsed.get("b"));
        assertEquals(4.9E-324, parsed.get("c"));
        assertEquals(1.786518802216E12, parsed.get("d"));
        assertEquals(-7.0, parsed.get("e"));
    }

    @Test
    void rejectsInputNestedDeeperThanTheLimitInsteadOfOverflowingTheStack() {
        // Without a depth limit this raises StackOverflowError, which is an
        // Error: callers catching MalformedJsonException would not catch it and
        // the build would die instead of reporting an unreadable record.
        StringBuilder deep = new StringBuilder();
        int levels = 20_000;
        for (int level = 0; level < levels; level++) {
            deep.append("{\"a\":");
        }
        deep.append("1");
        for (int level = 0; level < levels; level++) {
            deep.append('}');
        }

        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject(deep.toString()));
    }

    @Test
    void rejectsAnUnescapedControlCharacterInsideAString() {
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.parseObject("{\"a\":\"line\nbreak\"}"));
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.parseObject("{\"a\":\"tab\there\"}"));
    }

    @Test
    void rejectsAWholeNumberOutsideTheLongRange() {
        // Integral, finite, and far past Long.MAX_VALUE: the narrowing cast
        // would otherwise saturate and return a sentinel-looking id silently.
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.asLong(Json.parseObject("{\"a\":1e300}").get("a")));
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.asLong(Json.parseObject("{\"a\":-1e300}").get("a")));
    }

    @Test
    void acceptsNestingUpToTheLimit() {
        StringBuilder nested = new StringBuilder();
        // The actual boundary, not a comfortable value below it: 64 accepts and
        // 65 rejects.
        int levels = 64;
        for (int level = 0; level < levels; level++) {
            nested.append("{\"a\":");
        }
        nested.append("1");
        for (int level = 0; level < levels; level++) {
            nested.append('}');
        }

        assertTrue(Json.parseObject(nested.toString()).containsKey("a"));
    }

    @Test
    void rejectsNestingOneLevelPastTheLimit() {
        StringBuilder nested = new StringBuilder();
        int levels = 65;
        for (int level = 0; level < levels; level++) {
            nested.append("{\"a\":");
        }
        nested.append("1");
        for (int level = 0; level < levels; level++) {
            nested.append('}');
        }

        assertThrows(Json.MalformedJsonException.class, () -> Json.parseObject(nested.toString()));
    }

    @Test
    void countsSiblingsSeparatelyFromNesting() {
        // A record with many sibling ship entries is shallow, however long it is.
        StringBuilder wide = new StringBuilder("{\"ships\":[");
        for (int index = 0; index < 500; index++) {
            wide.append(index == 0 ? "" : ",").append("{\"shipId\":").append(index).append('}');
        }
        wide.append("]}");

        assertEquals(500, ((List<?>) Json.parseObject(wide.toString()).get("ships")).size());
    }

    @Test
    void readsWholeNumbersAndRejectsFractionalOnes() {
        assertEquals(3L, Json.asLong(Json.parseObject("{\"a\":3}").get("a")));
        assertEquals(-3L, Json.asLong(Json.parseObject("{\"a\":-3}").get("a")));
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.asLong(Json.parseObject("{\"a\":3.5}").get("a")));
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.asLong(Json.parseObject("{\"a\":\"3\"}").get("a")));
        assertThrows(Json.MalformedJsonException.class, () -> Json.asLong(null));
    }

    @Test
    void readsDoubles() {
        assertEquals(1.5, Json.asDouble(Json.parseObject("{\"a\":1.5}").get("a")));
        assertThrows(Json.MalformedJsonException.class,
                () -> Json.asDouble(Json.parseObject("{\"a\":true}").get("a")));
    }
}
