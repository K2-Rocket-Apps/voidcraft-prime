package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** ADR-0136's dropdown list: rows the key's size under it, over it where the screen's bottom is in the way. */
class HoloDropdownLayoutTest {

    @Test
    void theListOpensUnderTheKeyWhereItFits() {
        HoloDropdownLayout list = HoloDropdownLayout.of(100, 50, 200, 18, 4, 480);

        assertFalse(list.upward());
        assertEquals(68, list.top());
        assertEquals(68 + 4 * 18, list.bottom());
        assertEquals(OptionalInt.of(0), list.rowAt(150, 68));
        assertEquals(OptionalInt.of(3), list.rowAt(299, 68 + 4 * 18 - 1));
    }

    @Test
    void theListOpensOverTheKeyNearTheBottomOfTheScreen() {
        HoloDropdownLayout list = HoloDropdownLayout.of(100, 400, 200, 18, 4, 420);

        assertTrue(list.upward());
        assertEquals(400 - 4 * 18, list.top());
        assertEquals(400, list.bottom());
        assertEquals(OptionalInt.of(3), list.rowAt(150, 399));
    }

    @Test
    void theKeyAndEverythingOffTheListIsNoRow() {
        HoloDropdownLayout list = HoloDropdownLayout.of(100, 50, 200, 18, 4, 480);

        assertEquals(OptionalInt.empty(), list.rowAt(150, 55), "the key itself");
        assertEquals(OptionalInt.empty(), list.rowAt(99, 70));
        assertEquals(OptionalInt.empty(), list.rowAt(300, 70));
        assertEquals(OptionalInt.empty(), list.rowAt(150, list.bottom()));
    }

    @Test
    void aListThatFitsNeitherWayOpensDown() {
        assertFalse(HoloDropdownLayout.of(0, 10, 50, 18, 20, 100).upward());
    }
}
