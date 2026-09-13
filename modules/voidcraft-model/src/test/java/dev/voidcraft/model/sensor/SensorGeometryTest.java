package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: the observer-relative geometry a sweep answers in. Pure functions of two points and a
 * boresight — no ship, no registry, no truth.
 */
class SensorGeometryTest {

    private static final double TOLERANCE = 1.0e-9;

    @Nested
    @DisplayName("bearing is measured from north, clockwise, and never reaches a full turn")
    class Bearing {

        @Test
        void dueNorthIsZero() {
            assertEquals(0.0, SensorGeometry.bearingDegrees(
                    WorldPoint.ORIGIN, new WorldPoint(0, 0, -100)), TOLERANCE);
        }

        @Test
        void dueEastIsAQuarterTurn() {
            assertEquals(90.0, SensorGeometry.bearingDegrees(
                    WorldPoint.ORIGIN, new WorldPoint(100, 0, 0)), TOLERANCE);
        }

        @Test
        void dueSouthIsAHalfTurn() {
            assertEquals(180.0, SensorGeometry.bearingDegrees(
                    WorldPoint.ORIGIN, new WorldPoint(0, 0, 100)), TOLERANCE);
        }

        @Test
        void dueWestIsThreeQuarters() {
            assertEquals(270.0, SensorGeometry.bearingDegrees(
                    WorldPoint.ORIGIN, new WorldPoint(-100, 0, 0)), TOLERANCE);
        }

        @Test
        void heightDoesNotChangeABearing() {
            assertEquals(
                    SensorGeometry.bearingDegrees(WorldPoint.ORIGIN, new WorldPoint(100, 0, 0)),
                    SensorGeometry.bearingDegrees(WorldPoint.ORIGIN, new WorldPoint(100, 900, 0)),
                    TOLERANCE);
        }

        @Test
        void aContactDirectlyOverheadIsReportedAheadRatherThanRefused() {
            double bearing = SensorGeometry.bearingDegrees(WorldPoint.ORIGIN, new WorldPoint(0, 50, 0));
            assertTrue(bearing >= 0.0 && bearing < 360.0, "got " + bearing);
        }
    }

    @Nested
    @DisplayName("aspect is the angle off the array's own boresight")
    class Aspect {

        private static final WorldVector NORTH = new WorldVector(0, 0, -1);

        @Test
        void aTargetOnTheBoresightIsHeadOn() {
            assertEquals(0.0, SensorGeometry.aspectDegrees(
                    NORTH, WorldPoint.ORIGIN, new WorldPoint(0, 0, -100)), 1.0e-6);
        }

        @Test
        void aTargetAbeamIsAQuarterTurnOff() {
            assertEquals(90.0, SensorGeometry.aspectDegrees(
                    NORTH, WorldPoint.ORIGIN, new WorldPoint(100, 0, 0)), 1.0e-6);
        }

        @Test
        void aTargetAsternIsFullyOff() {
            assertEquals(180.0, SensorGeometry.aspectDegrees(
                    NORTH, WorldPoint.ORIGIN, new WorldPoint(0, 0, 100)), 1.0e-6);
        }

        @Test
        void aTargetAtTheArrayIsTreatedAsHeadOn() {
            assertEquals(0.0, SensorGeometry.aspectDegrees(
                    NORTH, WorldPoint.ORIGIN, WorldPoint.ORIGIN), TOLERANCE);
        }

        @Test
        void aBoresightOfNothingIsRefusedRatherThanGuessed() {
            assertThrows(IllegalArgumentException.class, () -> SensorGeometry.aspectDegrees(
                    WorldVector.ZERO, WorldPoint.ORIGIN, new WorldPoint(0, 0, -100)));
        }
    }

    @Nested
    @DisplayName("a hull between the observer and the target blocks the return")
    class Occlusion {

        private static final WorldPoint OBSERVER = WorldPoint.ORIGIN;
        private static final WorldPoint TARGET = new WorldPoint(0, 0, -1000);

        @Test
        void aHullOnTheLineBlocksIt() {
            assertTrue(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(0, 0, -500), 40.0));
        }

        @Test
        void aHullWellOffTheLineDoesNot() {
            assertFalse(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(400, 0, -500), 40.0));
        }

        @Test
        void aHullJustGrazingTheLineDoes() {
            assertTrue(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(39, 0, -500), 40.0));
            assertFalse(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(41, 0, -500), 40.0));
        }

        @Test
        void aHullBehindTheObserverDoesNot() {
            assertFalse(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(0, 0, 500), 40.0));
        }

        @Test
        void aHullBeyondTheTargetDoesNot() {
            assertFalse(SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(0, 0, -1500), 40.0));
        }

        @Test
        void anObserverAndTargetAtTheSamePointAreNeverOccluded() {
            assertFalse(SensorGeometry.occludes(OBSERVER, OBSERVER, new WorldPoint(0, 0, 0), 40.0));
        }

        @Test
        void aNegativeRadiusIsRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> SensorGeometry.occludes(OBSERVER, TARGET, new WorldPoint(0, 0, -500), -1.0));
        }
    }
}
