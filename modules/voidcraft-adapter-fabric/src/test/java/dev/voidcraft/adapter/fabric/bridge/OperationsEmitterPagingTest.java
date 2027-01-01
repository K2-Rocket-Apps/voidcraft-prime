package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Keeps all original signed-byte tractor key IDs while Operations cycles the emitter pairs. */
class OperationsEmitterPagingTest {

    @Test
    void nextWrapsThroughEveryPair() {
        assertEquals(0, OperationsConsoleMenu.nextPage(0, 0));
        assertEquals(0, OperationsConsoleMenu.nextPage(0, 1));
        assertEquals(0, OperationsConsoleMenu.nextPage(0, 2));
        assertEquals(1, OperationsConsoleMenu.nextPage(0, 3));
        assertEquals(1, OperationsConsoleMenu.nextPage(0, 6));
        assertEquals(2, OperationsConsoleMenu.nextPage(1, 6));
        assertEquals(0, OperationsConsoleMenu.nextPage(2, 6));
        assertEquals(0, OperationsConsoleMenu.nextPage(2, 2));
    }

    @Test
    void twelveEmittersAreSixPagesSoT7ToT12CanBeOrderedAlone() {
        assertEquals(3, OperationsConsoleMenu.nextPage(2, 12), "T7 and T8 are page 3");
        assertEquals(5, OperationsConsoleMenu.nextPage(4, 12), "T11 and T12 are page 5");
        assertEquals(0, OperationsConsoleMenu.nextPage(5, 12));
        assertEquals(0, OperationsConsoleMenu.nextPage(5, 40), "no page past the twelve a report carries");
        assertEquals(4, OperationsConsoleMenu.nextPage(3, 9), "nine emitters are five pages");
    }

    @Test
    void existingKeysResolveToDisplayedEmittersWithoutChangingTheirIds() {
        int holdT1 = TacticalTractorButtons.id(1, TacticalTractorButtons.Key.HOLD);
        int towT2 = TacticalTractorButtons.id(2, TacticalTractorButtons.Key.TOW);
        assertEquals(-109, holdT1);
        assertEquals(-125, towT2);
        assertEquals(1, TacticalTractorButtons.pageKeyOf(holdT1, 0).orElseThrow().slot());
        assertEquals(3, TacticalTractorButtons.pageKeyOf(holdT1, 2).orElseThrow().slot());
        assertEquals(6, TacticalTractorButtons.pageKeyOf(towT2, 4).orElseThrow().slot());
        assertEquals(TacticalTractorButtons.Key.TOW,
                TacticalTractorButtons.pageKeyOf(towT2, 4).orElseThrow().key());
        assertTrue(TacticalTractorButtons.pageKeyOf(127, 4).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> TacticalTractorButtons.pageKeyOf(holdT1, 3));
    }
}
