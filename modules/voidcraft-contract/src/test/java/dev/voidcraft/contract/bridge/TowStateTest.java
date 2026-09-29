package dev.voidcraft.contract.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #276 (tractor T4): the Helm's tow state is exactly its two facts, and each state answers them
 * back; the byte a readout carries is the ordinal, so the order is pinned.
 */
class TowStateTest {

    @Test
    @DisplayName("towing and held map to one state each, and each state answers both back")
    void twoFactsOneState() {
        for (boolean towing : List.of(false, true)) {
            for (boolean held : List.of(false, true)) {
                TowState state = TowState.of(towing, held);
                assertEquals(towing, state.towing(), state.name());
                assertEquals(held, state.held(), state.name());
            }
        }
        assertEquals(TowState.NONE, TowState.of(false, false));
        assertEquals(TowState.TOWING, TowState.of(true, false));
        assertEquals(TowState.HELD, TowState.of(false, true));
        assertEquals(TowState.TOWING_AND_HELD, TowState.of(true, true));
    }

    @Test
    @DisplayName("the wire byte is the ordinal, in this order")
    void theOrderIsPinned() {
        assertEquals(List.of(TowState.NONE, TowState.TOWING, TowState.HELD, TowState.TOWING_AND_HELD),
                List.of(TowState.values()));
    }
}
