package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FlakCameraKickTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();
    private static final AccessibilityConfig CALM = new AccessibilityConfig(false, false, true, 1.0, false, true);
    private static final AccessibilityConfig STILL = new AccessibilityConfig(true, false, false, 1.0, false, true);

    private static double kickAfterOneShot(ComponentGrade grade, double distance, AccessibilityConfig config) {
        FlakCameraKick camera = new FlakCameraKick();
        camera.fired(grade, distance);
        camera.advance();
        return -camera.offset(0.0, config)[0];
    }

    private static double peakShake(ComponentGrade grade, double distance, AccessibilityConfig config) {
        FlakCameraKick camera = new FlakCameraKick();
        camera.burst(grade, distance, 1.0, false);
        double peak = 0.0;
        for (int i = 0; i < 12; i++) {
            camera.advance();
            double[] o = camera.offset(0.0, config);
            peak = Math.max(peak, Math.abs(o[0]) + Math.abs(o[1]) + Math.abs(o[2]));
        }
        return peak;
    }

    @Test
    @DisplayName("the kick grows with the gun's class and fades with distance")
    void kickIsProportional() {
        double light = kickAfterOneShot(ComponentGrade.LIGHT, 2.0, FULL);
        double standard = kickAfterOneShot(ComponentGrade.STANDARD, 2.0, FULL);
        double capital = kickAfterOneShot(ComponentGrade.CAPITAL, 2.0, FULL);
        assertTrue(light > 0.0 && light < standard && standard < capital, light + " " + standard + " " + capital);
        assertTrue(kickAfterOneShot(ComponentGrade.CAPITAL, 20.0, FULL) < capital);
        assertEquals(0.0, kickAfterOneShot(ComponentGrade.LIGHT, 50.0, FULL), 1e-12, "out of reach: nothing");
    }

    @Test
    @DisplayName("bursts shake by class, and a battery firing at once is capped")
    void shakeIsProportionalAndCapped() {
        assertTrue(peakShake(ComponentGrade.LIGHT, 5.0, FULL) < peakShake(ComponentGrade.CAPITAL, 5.0, FULL));
        FlakCameraKick camera = new FlakCameraKick();
        for (int i = 0; i < 40; i++) {
            camera.fired(ComponentGrade.CAPITAL, 0.0);
            camera.burst(ComponentGrade.CAPITAL, 0.0, 1.0, true);
        }
        camera.advance();
        double[] o = camera.offset(1.0, FULL);
        assertTrue(Math.abs(o[0]) <= FlakCameraKick.MAX_KICK_DEGREES + FlakCameraKick.MAX_SHAKE_DEGREES);
        assertTrue(Math.abs(o[2]) <= FlakCameraKick.MAX_SHAKE_DEGREES);
    }

    @Test
    @DisplayName("reduced shake is a quarter, reduced motion is none, and it settles")
    void reducibleAndSettles() {
        double full = kickAfterOneShot(ComponentGrade.CAPITAL, 1.0, FULL);
        assertEquals(full * FlakCameraKick.REDUCED_SHARE, kickAfterOneShot(ComponentGrade.CAPITAL, 1.0, CALM), 1e-9);
        assertEquals(0.0, kickAfterOneShot(ComponentGrade.CAPITAL, 1.0, STILL), 1e-12);
        assertEquals(0.0, peakShake(ComponentGrade.CAPITAL, 1.0, STILL), 1e-12);
        FlakCameraKick camera = new FlakCameraKick();
        camera.burst(ComponentGrade.CAPITAL, 0.0, 1.0, true);
        for (int i = 0; i < 60; i++) {
            camera.advance();
        }
        assertFalse(camera.active());
    }
}
