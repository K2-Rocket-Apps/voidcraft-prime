package dev.voidcraft.adapter.fabric.client.projectile;

import static dev.voidcraft.model.component.ComponentGrade.CAPITAL;
import static dev.voidcraft.model.component.ComponentGrade.LIGHT;
import static dev.voidcraft.model.component.ComponentGrade.STANDARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NullstarRingMathTest {

    @Test
    void ringFollowsVisualScheduleAndNeverLagsServer() {
        assertEquals(0.0, NullstarRingMath.radius(CAPITAL, 0, 0, false, 160), 1e-9);
        double vis = NullstarRingMath.radius(CAPITAL, 40, 10, false, 160);
        assertTrue(vis >= 10);
        assertEquals(500.0, NullstarRingMath.radius(CAPITAL, 1, 500, false, 160), 1e-9);
        assertTrue(NullstarRingMath.alpha(CAPITAL, 80, false) > 0, "holds until WaveEnd if server still running");
        assertEquals(0.0, NullstarRingMath.alpha(CAPITAL, 90, true), 1e-9, "fades 10 ticks after end/deadline");
    }

    @Test
    void visualSchedulesAreTwoThreeFourSeconds() {
        assertEquals(40, NullstarRingMath.visualTicks(LIGHT));
        assertEquals(60, NullstarRingMath.visualTicks(STANDARD));
        // ADR-0174 D6: the reduced capital round rings for 3.5 s; the strategic round, the old capital round, 4 s.
        assertEquals(70, NullstarRingMath.visualTicks(CAPITAL));
        assertEquals(75, NullstarRingMath.visualTicks(dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL));
        assertEquals(80, NullstarRingMath.visualTicks(dev.voidcraft.model.component.ComponentGrade.STRATEGIC));
    }

    @Test
    void lateEndHoldsUntilEndThenFades() {
        assertEquals(1.0, NullstarRingMath.alpha(LIGHT, 55, 55L), 1e-9);
        assertEquals(0.5, NullstarRingMath.alpha(LIGHT, 60, 55L), 1e-9);
        assertTrue(NullstarRingMath.done(LIGHT, 66, 55L));
    }

    @Test
    void endedRingOvershootsFinalRadius() {
        assertEquals(115.0, NullstarRingMath.radius(CAPITAL, 80, 0, true, 100), 1e-9);
    }

    @Test
    void flashLastsSixTicks() {
        assertEquals(1.0, NullstarRingMath.flashAlpha(0), 1e-9);
        assertEquals(0.0, NullstarRingMath.flashAlpha(6), 1e-9);
    }
}
