package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0135 Amendment 3: the projection every page of the Tactical holo console shares. */
class HoloCamTest {

    private static final double FOV = 0.7;

    @Test
    @DisplayName("an orbit's target lands in the middle of its viewport, at the orbit's distance")
    void targetIsCentred() {
        HoloCam cam = HoloCam.orbit(100, 50, 400, 200, 0.4, 0.3, 30, 5, 6, 7, FOV);
        double[] out = new double[4];
        assertTrue(cam.project(5, 6, 7, out));
        assertEquals(300.0, out[0], 1.0e-9);
        assertEquals(150.0, out[1], 1.0e-9);
        assertEquals(30.0, out[2], 1.0e-9);
    }

    @Test
    @DisplayName("looking along +Z, +X is on the left and +Y is up: the game's own handedness")
    void handedness() {
        HoloCam cam = HoloCam.orbit(0, 0, 200, 200, 0.0, 0.0, 10, 0, 0, 0, FOV);
        double[] out = new double[4];
        assertTrue(cam.project(1, 0, 0, out));
        assertTrue(out[0] < 100.0, "east of the target is drawn to the left when facing south");
        assertTrue(cam.project(0, 1, 0, out));
        assertTrue(out[1] < 100.0, "above the target is drawn higher");
        assertEquals(0.0, cam.eyeX(), 1.0e-9);
        assertEquals(-10.0, cam.eyeZ(), 1.0e-9);
    }

    @Test
    @DisplayName("a positive pitch puts the camera above its target, and far ground higher on the screen")
    void pitchLooksDown() {
        HoloCam cam = HoloCam.orbit(0, 0, 200, 200, 0.0, 0.6, 10, 0, 0, 0, FOV);
        assertTrue(cam.eyeY() > 0.0);
        double[] near = new double[4];
        double[] far = new double[4];
        assertTrue(cam.project(0, 0, -2, near));
        assertTrue(cam.project(0, 0, 2, far));
        assertTrue(far[1] < near[1]);
        assertTrue(far[2] > near[2]);
    }

    @Test
    @DisplayName("a point behind the camera is refused, never mirrored onto the screen")
    void behindIsRefused() {
        HoloCam cam = HoloCam.eye(0, 0, 200, 200, 0, 0, 0, 0.0, 0.0, FOV);
        double[] out = new double[4];
        assertTrue(cam.project(0, 0, 50, out));
        assertFalse(cam.project(0, 0, -50, out));
    }

    @Test
    @DisplayName("an eye looks where its yaw and pitch say: yaw turns from +Z toward +X, pitch climbs")
    void eyeLooksWhereTold() {
        double yaw = 0.7;
        double pitch = 0.25;
        HoloCam cam = HoloCam.eye(0, 0, 300, 200, 3, 4, 5, yaw, pitch, FOV);
        double[] out = new double[4];
        double fx = Math.cos(pitch) * Math.sin(yaw);
        double fy = Math.sin(pitch);
        double fz = Math.cos(pitch) * Math.cos(yaw);
        assertTrue(cam.project(3 + fx * 100, 4 + fy * 100, 5 + fz * 100, out));
        assertEquals(150.0, out[0], 1.0e-6);
        assertEquals(100.0, out[1], 1.0e-6);
        assertEquals(100.0, out[2], 1.0e-6);
    }

    @Test
    @DisplayName("a shape twice as far is drawn half as large")
    void perspective() {
        HoloCam cam = HoloCam.eye(0, 0, 200, 200, 0, 0, 0, 0.0, 0.0, FOV);
        double[] near = new double[4];
        double[] far = new double[4];
        assertTrue(cam.project(0, 0, 10, near));
        assertTrue(cam.project(0, 0, 20, far));
        assertEquals(near[3] / 2.0, far[3], 1.0e-9);
    }

    @Test
    @DisplayName("turning toward an angle goes the short way round")
    void turnsTheShortWay() {
        assertEquals(-3.1, HoloCam.turnToward(3.1, -3.1 + 2 * Math.PI, 1.0) - 2 * Math.PI, 1.0e-9);
        double moved = HoloCam.turnToward(3.0, -3.0, 0.5);
        assertTrue(moved > 3.0, "from 3.0 toward -3.0 the short way is on through pi, not back through zero");
    }

    @Test
    @DisplayName("a viewport with no size, or a field of view outside 0..pi, is refused")
    void refusesNonsense() {
        assertThrows(IllegalArgumentException.class, () -> HoloCam.orbit(0, 0, 0, 10, 0, 0, 1, 0, 0, 0, FOV));
        assertThrows(IllegalArgumentException.class, () -> HoloCam.orbit(0, 0, 10, 10, 0, 0, 1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> HoloCam.orbit(0, 0, 10, 10, 0, 0, -1, 0, 0, 0, FOV));
    }
}
