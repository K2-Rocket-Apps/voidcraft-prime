package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.tractor.TractorMode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0119 Amendment 1: the Operations console's master keys are pinned, each orders its own mode, and none meets
 * another key the Operations console sends.
 */
class OperationsMasterButtonsTest {

    @Test
    @DisplayName("the master keys are pinned: 1 Hold, 2 Pull, 3 Push, 4 Tow, 5 Dock, 6 Release")
    void idsArePinned() {
        TractorMode[] expected = {
            TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH, TractorMode.TOW, TractorMode.DOCK,
            TractorMode.RELEASE,
        };
        for (int index = 0; index < expected.length; index++) {
            assertEquals(index + 1, OperationsMasterButtons.id(expected[index]));
            assertEquals(Optional.of(expected[index]), OperationsMasterButtons.modeOf(index + 1));
        }
        assertEquals(Optional.empty(), OperationsMasterButtons.modeOf(0));
        assertEquals(Optional.empty(), OperationsMasterButtons.modeOf(7));
    }

    @Test
    @DisplayName("no master key is a per-emitter key, a designation key, a viewer key or Next Emitters")
    void noMasterKeyMeetsAnotherOperationsKey() {
        for (int id = OperationsMasterButtons.FIRST; id <= OperationsMasterButtons.LAST; id++) {
            assertTrue(id >= Byte.MIN_VALUE && id <= Byte.MAX_VALUE, id + " is not a signed byte");
            assertFalse(TacticalTractorButtons.keyOf(id).isPresent(), id + " is a per-emitter key");
            assertFalse(ViewerButtons.requestOf(id).isPresent(), id + " is a viewer key");
            assertTrue(id != BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT
                    && id != BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET
                    && id != OperationsConsoleMenu.BUTTON_NEXT_EMITTERS, id + " is another Operations key");
        }
    }
}
