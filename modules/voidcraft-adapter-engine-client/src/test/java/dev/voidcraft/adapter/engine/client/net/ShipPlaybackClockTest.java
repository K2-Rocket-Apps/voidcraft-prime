package dev.voidcraft.adapter.engine.client.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class ShipPlaybackClockTest {
    private static final long MS = 1_000_000;
    private static final double EPSILON = 1e-9;
    private final ShipPlaybackClock clock = new ShipPlaybackClock();

    @Test
    void drawTwoTicksBehindIncludingBetweenPackets() {
        assertTrue(clock.accept(100, 0));
        assertEquals(98, clock.time(0), EPSILON);
        assertEquals(98.5, clock.time(25 * MS), EPSILON);
        assertTrue(clock.accept(101, 50 * MS));
        assertEquals(99, clock.time(50 * MS), EPSILON);
    }

    @Test
    void lostRepeatedAndLateBundlesNeverRewindTheTimeline() {
        clock.accept(100, 0);
        assertTrue(clock.accept(103, 150 * MS));
        assertFalse(clock.accept(103, 155 * MS));
        assertFalse(clock.accept(101, 160 * MS));
        assertEquals(101.5, clock.time(175 * MS), EPSILON);
    }

    @Test
    void correctInBothDirectionsWithinTenPercentAndStopAtTheTargetRate() {
        clock.accept(100, 0);
        clock.accept(102, 50 * MS);
        assertEquals(99, clock.time(50 * MS), EPSILON);
        assertEquals(100.1, clock.time(100 * MS), EPSILON);
        assertEquals(112, clock.time(650 * MS), EPSILON);
        clock.accept(113, 650 * MS);
        assertEquals(112.9, clock.time(700 * MS), EPSILON);
        assertEquals(123, clock.time(1250 * MS), EPSILON);
    }

    @Test
    void jumpAfterThreeSecondsOfSilenceButNotAtExactlyTenTicksOfError() {
        clock.accept(100, 0);
        clock.accept(110, 0);
        assertEquals(98, clock.time(0), EPSILON);
        clock.accept(111, 0);
        assertEquals(109, clock.time(0), EPSILON);
        assertEquals(151, clock.time(3000 * MS), EPSILON);
        clock.accept(171, 3000 * MS);
        assertEquals(169, clock.time(3000 * MS), EPSILON);
    }

    @Test
    void contactWaitsForARealPoseWhileFreeFlightOnlyPredictsUntilItsDeadline() {
        clock.accept(100, 0);
        assertEquals(98, clock.poseTime(100, 1, true, 0), EPSILON);
        assertEquals(100, clock.poseTime(100, 1, true, 3000 * MS), EPSILON);
        assertEquals(106, clock.poseTime(100, 1, false, 3000 * MS), EPSILON);
        assertEquals(140, clock.poseTime(100, 255, false, 3000 * MS), EPSILON);
    }

    @Test
    void rejectBadTimingAndAllowWrapOfTheMonotonicNanosecondCounter() {
        assertThrows(IllegalStateException.class, () -> clock.time(0));
        assertThrows(IllegalArgumentException.class, () -> clock.accept(-1, 0));
        clock.accept(200, Long.MAX_VALUE - 25 * MS);
        assertEquals(199, clock.time(Long.MIN_VALUE + 25 * MS - 1), EPSILON);
        assertThrows(IllegalArgumentException.class, () -> clock.poseTime(200, 256, false, 0));
    }
}
