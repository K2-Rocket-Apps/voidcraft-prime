package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

class DebrisPassTest {
    private static final WorldVector FAST = new WorldVector(1.5, 0, 0);

    @Test
    void onlyAFastApproachingShardPassingWithinTwoMetresIsAudible() {
        var incoming = new WorldVector(4, 1, 0);
        assertTrue(DebrisPass.nearMiss(incoming, FAST));
        assertFalse(DebrisPass.nearMiss(incoming, FAST.scaled(-1)));
        assertFalse(DebrisPass.nearMiss(incoming, FAST.scaled(0.1)));
        assertFalse(DebrisPass.nearMiss(new WorldVector(4, 3, 0), FAST));
        assertFalse(DebrisPass.nearMiss(new WorldVector(25, 1, 0), FAST));
    }

    @Test
    void pitchFollowsRadialSpeedWithFiniteLimitsEvenAtClosestApproach() {
        assertTrue(DebrisPass.pitch(FAST, FAST) > 1);
        assertTrue(DebrisPass.pitch(FAST, FAST.scaled(-1)) < 1);
        assertEquals(1, DebrisPass.pitch(FAST, new WorldVector(0, 1, 0)));
        assertEquals(1, DebrisPass.pitch(WorldVector.ZERO, FAST));
        assertTrue(DebrisPass.pitch(FAST, FAST.scaled(-1000)) >= 0.8);
        assertTrue(DebrisPass.pitch(FAST, FAST.scaled(1000)) <= 1.3);
    }
}
