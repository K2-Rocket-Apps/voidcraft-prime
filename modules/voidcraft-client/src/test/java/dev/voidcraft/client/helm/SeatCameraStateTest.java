package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SeatCameraStateTest {

    @Test
    void fpvAndChaseAreExclusiveAndFallbackKeepsChairHolograms() {
        SeatCameraState state = new SeatCameraState();
        state.toggleFpv();
        assertEquals(SeatCameraState.Mode.EXTERIOR_FPV, state.requested());
        assertEquals(SeatCameraState.Mode.CHAIR, state.resolved());
        state.resolve(true);
        assertTrue(state.hologramHud());
        state.toggleChase();
        state.resolve(true);
        assertEquals(SeatCameraState.Mode.CHASE, state.resolved());
        assertFalse(state.hologramHud());
        state.resolve(false);
        assertEquals(SeatCameraState.Mode.CHAIR, state.resolved());
        assertTrue(state.hologramHud());
        state.reset();
        state.resolve(true);
        assertEquals(SeatCameraState.Mode.CHAIR, state.requested());
        assertEquals(SeatCameraState.Mode.CHAIR, state.resolved());
    }
}
