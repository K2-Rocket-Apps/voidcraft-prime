package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A ship goes to warp bow first, down her lane: the heading the warp turns her to, and when it must. */
class WarpHeadingTest {

    private static final double S = Math.sqrt(0.5);

    @Test
    void aClampedHullMayStillNeedLevellingWithHerBowOnTheLane() {
        Rotation rolled = Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2);
        assertTrue(WarpHeading.needsAlign(rolled, 0, 1));
    }

    @Test
    @DisplayName("the lane's heading points her bow down the lane, every way round the compass")
    void theBowPointsDownTheLane() {
        for (int degrees = 0; degrees < 360; degrees += 15) {
            double a = Math.toRadians(degrees);
            double dx = Math.sin(a);
            double dz = Math.cos(a);
            WorldVector bow = WarpHeading.alongLane(dx * 7, dz * 7).rotate(new ModelVector(0, 0, 1));
            assertEquals(dx, bow.x(), 1e-9, "x at " + degrees);
            assertEquals(0, bow.y(), 1e-9, "level at " + degrees);
            assertEquals(dz, bow.z(), 1e-9, "z at " + degrees);
        }
    }

    @Test
    @DisplayName("yaw is Minecraft's: south 0, west 90, north 180, east -90")
    void yawIsMinecrafts() {
        assertEquals(0, WarpHeading.yawDegrees(Rotation.IDENTITY), 1e-9);
        assertEquals(90, WarpHeading.yawDegrees(WarpHeading.alongLane(-1, 0)), 1e-9);
        assertEquals(180, Math.abs(WarpHeading.yawDegrees(WarpHeading.alongLane(0, -1))), 1e-9);
        assertEquals(-90, WarpHeading.yawDegrees(WarpHeading.alongLane(1, 0)), 1e-9);
    }

    @Test
    @DisplayName("seen live: arrived at Centauri facing -135, the lane home runs the other way and she must turn")
    void theTripHomeIsTurnedFirst() {
        // She came down the Sol -> Centauri lane (+x, -z) and was left facing it: heading -135.
        Rotation arrived = WarpHeading.alongLane(S, -S);
        assertEquals(-135, WarpHeading.yawDegrees(arrived), 1e-9);
        // Home runs (-x, +z): straight behind her.
        assertTrue(WarpHeading.needsAlign(arrived, -S, S));
        double turn = WarpHeading.turnDegrees(WarpHeading.yawDegrees(arrived),
                WarpHeading.yawDegrees(WarpHeading.alongLane(-S, S)));
        assertEquals(180, Math.abs(turn), 1e-9);
        // Going on the same way needs no turn.
        assertFalse(WarpHeading.needsAlign(arrived, S * 3, -S * 3));
    }

    @Test
    @DisplayName("within the tolerance she goes as she points; past it she is turned")
    void theTolerance() {
        Rotation south = Rotation.IDENTITY;
        double small = Math.toRadians(WarpHeading.ALIGN_TOLERANCE_DEGREES * 0.5);
        double large = Math.toRadians(WarpHeading.ALIGN_TOLERANCE_DEGREES * 2);
        assertFalse(WarpHeading.needsAlign(south, Math.sin(small), Math.cos(small)));
        assertTrue(WarpHeading.needsAlign(south, Math.sin(large), Math.cos(large)));
    }

    @Test
    @DisplayName("a turn is the short way round, across the seam at 180")
    void turnsWrap() {
        assertEquals(20, WarpHeading.turnDegrees(170, -170), 1e-9);
        assertEquals(-20, WarpHeading.turnDegrees(-170, 170), 1e-9);
        assertEquals(180, WarpHeading.turnDegrees(0, 180), 1e-9);
        assertEquals(180, WarpHeading.turnDegrees(0, -180), 1e-9);
        assertEquals(-90, WarpHeading.turnDegrees(45, -45 - 360), 1e-9);
    }

    @Test
    @DisplayName("a lane with no level direction is refused")
    void aLaneNeedsADirection() {
        assertThrows(IllegalArgumentException.class, () -> WarpHeading.alongLane(0, 0));
        assertThrows(IllegalArgumentException.class, () -> WarpHeading.alongLane(Double.NaN, 1));
    }
}
