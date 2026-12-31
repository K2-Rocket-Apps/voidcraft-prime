package dev.voidcraft.model.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TeleportTurnTest {

    private static final double HALF = Math.sqrt(0.5);

    @Test
    void aTurnIsMeasuredTheShortWayRoundWhateverTheSign() {
        assertEquals(0, TeleportTurn.degrees(0, 0, 0, 1, 0, 0, 0, -1), 1e-9);
        assertEquals(90, TeleportTurn.degrees(0, 0, 0, 1, 0, HALF, 0, HALF), 1e-9);
        assertEquals(90, TeleportTurn.degrees(0, 0, 0, 1, 0, -HALF, 0, -HALF), 1e-9);
        assertEquals(180, TeleportTurn.degrees(0, 0, 0, 1, 0, 1, 0, 0), 1e-9);
    }

    @Test
    void aFlownTurnIsNoTeleportAndAWarpSwingIs() {
        assertFalse(TeleportTurn.teleported(22.5));
        assertTrue(TeleportTurn.teleported(88));
    }
}
