package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FlakTurretLodTest {

    @Test
    void detailFallsAwayWithDistance() {
        assertEquals(FlakTurretLod.NEAR, FlakTurretLod.of(10.0, FlakBurstPlan.Quality.HIGH));
        assertEquals(FlakTurretLod.MID, FlakTurretLod.of(50.0, FlakBurstPlan.Quality.HIGH));
        assertEquals(FlakTurretLod.FAR, FlakTurretLod.of(150.0, FlakBurstPlan.Quality.HIGH));
        assertTrue(FlakTurretLod.NEAR.drawsFlashDetail());
        assertFalse(FlakTurretLod.MID.drawsFlashDetail());
        assertTrue(FlakTurretLod.MID.drawsCheeks() && FlakTurretLod.MID.drawsGlow());
        assertFalse(FlakTurretLod.FAR.drawsCheeks() || FlakTurretLod.FAR.drawsGlow());
    }

    @Test
    void aLowerPresetDropsDetailNearer() {
        assertEquals(FlakTurretLod.NEAR, FlakTurretLod.of(20.0, FlakBurstPlan.Quality.HIGH));
        assertEquals(FlakTurretLod.MID, FlakTurretLod.of(20.0, FlakBurstPlan.Quality.LOW));
        assertEquals(FlakTurretLod.MID, FlakTurretLod.of(60.0, FlakBurstPlan.Quality.MEDIUM));
        assertEquals(FlakTurretLod.FAR, FlakTurretLod.of(60.0, FlakBurstPlan.Quality.LOW));
    }

    @Test
    void aTurretIsDrawnFartherThanMinecraftsDefaultAndABadDistanceIsNear() {
        assertTrue(FlakTurretLod.VIEW_BLOCKS > 64);
        assertEquals(FlakTurretLod.NEAR, FlakTurretLod.of(Double.NaN, FlakBurstPlan.Quality.LOW));
    }
}
