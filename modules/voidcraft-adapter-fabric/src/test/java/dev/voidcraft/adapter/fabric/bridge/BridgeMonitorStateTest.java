package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Public block-face telemetry stays bounded, rate-limited, and cleared on link loss. */
class BridgeMonitorStateTest {

    @Test
    void changedTelemetryIsCopiedAndCoalescedForTwentyTicks() {
        BridgeMonitorState state = new BridgeMonitorState();
        int[] source = new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE];
        source[BridgeStationBlockEntity.IDX_PRESENT] = 1;
        source[BridgeStationBlockEntity.ENG_IDX_CEILING] = 350;
        state.observe(source, 1);
        assertTrue(state.shouldSend(1));
        state.sent(1);

        source[BridgeStationBlockEntity.ENG_IDX_CEILING] = 900;
        assertArrayEquals(new int[] {1, 0, 350, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, state.copy());
        int[] leakedCopy = state.copy();
        leakedCopy[BridgeStationBlockEntity.ENG_IDX_CEILING] = -7;
        state.observe(source, 2);
        assertFalse(state.shouldSend(20));
        assertTrue(state.shouldSend(21));
        assertTrue(state.copy()[BridgeStationBlockEntity.ENG_IDX_CEILING] == 900);
        state.sent(21);
        assertFalse(state.shouldSend(120));
        assertTrue(state.shouldSend(121));
    }

    @Test
    void lostLinkAndMalformedPayloadClearThePriorInstrument() {
        BridgeMonitorState state = new BridgeMonitorState();
        int[] live = new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE];
        live[BridgeStationBlockEntity.IDX_PRESENT] = 1;
        live[BridgeStationBlockEntity.ENG_IDX_ALARM] = 2;
        state.observe(live, 50);
        state.sent(50);
        state.observe(new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE], 51);
        assertFalse(state.shouldSend(69));
        assertTrue(state.shouldSend(70));
        assertArrayEquals(new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE], state.copy());

        state.accept(live, 80);
        state.accept(new int[] {1, 2}, 81);
        assertArrayEquals(new int[BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE], state.copy());
        assertThrows(IllegalArgumentException.class, () -> state.observe(new int[14], 90));
    }
}
