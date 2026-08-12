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
}
