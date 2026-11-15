package dev.voidcraft.bootstrap.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The strict reader's nesting rule: 16 containers open at once, counting the document itself. */
class StrictJsonTest {

    private static String nested(int containers, String leaf) {
        return "[".repeat(containers) + leaf + "]".repeat(containers);
    }

    @Test
    @DisplayName("16 containers deep is accepted, with a value inside or without, and 17 is refused")
    void depthBoundary() {
        // A review found the count was off by one and that a scalar inside the deepest container was
        // refused while an empty container of the same depth was not.
        assertDoesNotThrow(() -> StrictJson.parse(nested(16, "1")));
        assertDoesNotThrow(() -> StrictJson.parse(nested(16, "")));
        assertDoesNotThrow(() -> StrictJson.parse("{\"a\":" + nested(15, "\"deep\"") + "}"));

        StrictJson.FormatException tooDeep = assertThrows(StrictJson.FormatException.class,
                () -> StrictJson.parse(nested(17, "1")));
        assertTrue(tooDeep.getMessage().contains("16"), tooDeep.getMessage());
        assertThrows(StrictJson.FormatException.class, () -> StrictJson.parse(nested(17, "")));
        assertThrows(StrictJson.FormatException.class, () -> StrictJson.parse("{\"a\":" + nested(16, "1") + "}"));
    }
}
