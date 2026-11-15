package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Task #34 (ADR-0099): the flight view's chase camera and navigation plot, in the Helm's own conventions. */
class FlightViewGeometryTest {

    @Test
    @DisplayName("the chase camera stands behind her and above, and looks along her heading, slightly down")
    void theCameraFollowsHerHeading() {
        // Bow along +Z: Minecraft yaw 0.
        ChaseCamera.Pose south = ChaseCamera.behind(10, 70, 20, 0, 0, 1, 50);
        assertEquals(ChaseCamera.distanceFor(50), 20 - south.z(), 1e-9, "behind her, along -Z");
        assertEquals(10, south.x(), 1e-9);
        assertTrue(south.y() > 70, "above her");
        assertEquals(0.0f, south.yaw(), 1e-4f);
        assertTrue(south.pitch() > 0 && south.pitch() < 45, "looking down at her, not at the ground: " + south.pitch());
        // Bow along -X, a turn to starboard: yaw 90, as her heading reads.
        ChaseCamera.Pose west = ChaseCamera.behind(0, 0, 0, -1, 0, 0, 50);
        assertEquals(90.0f, west.yaw(), 1e-4f);
        assertTrue(west.x() > 0, "behind her is +X");
        // Climbing steeply, the camera still follows her heading and keeps the horizon level.
        ChaseCamera.Pose climbing = ChaseCamera.behind(0, 0, 0, 0, 0.9, 0.1, 50);
        assertEquals(0.0f, climbing.yaw(), 1e-4f);
        // Straight up she has no heading; the camera does not fail.
        ChaseCamera.Pose up = ChaseCamera.behind(0, 0, 0, 0, 1, 0, 50);
        assertTrue(Double.isFinite(up.x()) && Double.isFinite(up.pitch()));
    }

    @Test
    @DisplayName("the camera stands a little more than her length back, never closer than 24 m nor farther than 400")
    void distanceScalesWithHerLength() {
        assertEquals(ChaseCamera.MIN_DISTANCE, ChaseCamera.distanceFor(0), 0.0);
        assertEquals(72.0, ChaseCamera.distanceFor(50), 1e-9, "the Endeavour, about 50 m");
        assertEquals(ChaseCamera.MAX_DISTANCE, ChaseCamera.distanceFor(900), 0.0, "the Cosco");
    }

    @Test
    void retractedCameraStillLooksAtTheSamePointAheadOfTheShip() {
        ChaseCamera.Pose pose = ChaseCamera.behind(10, 70, 20, 0, 0, 1, 50, 30);
        assertEquals(-10, pose.z(), 1e-9);
        assertEquals(80.5, pose.y(), 1e-9);
        assertEquals(Math.toDegrees(Math.atan2(10.5, 55)), pose.pitch(), 1e-5);
        assertEquals(0, pose.yaw(), 1e-6);
    }

    @Test
    @DisplayName("the plot is heading-up: ahead is up, starboard is right, astern is down")
    void thePlotIsHeadingUp() {
        // Heading 0 is +Z; starboard of a bow along +Z is -X (ADR-0062).
        NavPlot.Mark ahead = NavPlot.place(0, 0, 0, 0, 50, 100);
        assertEquals(0.0, ahead.x(), 1e-9);
        assertEquals(-0.5, ahead.y(), 1e-9);
        NavPlot.Mark starboard = NavPlot.place(0, 0, 0, -50, 0, 100);
        assertEquals(0.5, starboard.x(), 1e-9);
        assertEquals(0.0, starboard.y(), 1e-9);
        NavPlot.Mark astern = NavPlot.place(0, 0, 0, 0, -50, 100);
        assertEquals(0.5, astern.y(), 1e-9);
        // Turned to heading 90 (bow along -X), a point along -X is dead ahead.
        NavPlot.Mark turned = NavPlot.place(0, 0, 90, -80, 0, 100);
        assertEquals(0.0, turned.x(), 1e-9);
        assertEquals(-0.8, turned.y(), 1e-9);
        assertEquals(80.0, turned.distanceMetres(), 1e-9);
        assertFalse(turned.beyond());
    }

    @Test
    @DisplayName("a point past the outer ring is pinned to it, on its bearing, and says so")
    void farPointsArePinnedToTheRing() {
        NavPlot.Mark far = NavPlot.place(0, 0, 0, 0, 900, 250);
        assertTrue(far.beyond());
        assertEquals(-1.0, far.y(), 1e-9);
        assertEquals(900.0, far.distanceMetres(), 1e-9);
    }

    @Test
    @DisplayName("the bearing is the Helm's: 0 along +Z, 90 along -X, as the autopilot's route reads it")
    void bearingsMatchTheHelm() {
        assertEquals(0.0, NavPlot.bearing(0, 0, 0, 10), 1e-9);
        assertEquals(90.0, NavPlot.bearing(0, 0, -10, 0), 1e-9);
        assertEquals(180.0, NavPlot.bearing(0, 0, 0, -10), 1e-9);
        assertEquals(270.0, NavPlot.bearing(0, 0, 10, 0), 1e-9);
    }

    @Test
    @DisplayName("the plot's scale is the smallest ring that holds the farthest point with a margin")
    void theScaleHoldsTheFarthestPoint() {
        assertEquals(100, NavPlot.scaleFor(0), 0.0);
        assertEquals(100, NavPlot.scaleFor(90), 0.0);
        assertEquals(250, NavPlot.scaleFor(91), 0.0);
        assertEquals(1_000, NavPlot.scaleFor(600), 0.0);
        assertEquals(25_000, NavPlot.scaleFor(1e9), 0.0);
    }
}
