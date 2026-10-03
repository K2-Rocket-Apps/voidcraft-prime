package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.RestWatch.Reading;
import org.junit.jupiter.api.Test;

class RestWatchTest {

    private static Reading at(double speed, double spin) {
        return new Reading(speed, spin, 0.0, 0.0, 0.0);
    }

    private static Reading placed(double y) {
        return new Reading(0.0, 0.0, 0.0, y, 0.0);
    }

    private static RestWatch watch(int ticks) {
        return new RestWatch(0.1, 0.005, ticks, 0.02);
    }

    @Test
    void aHullIsAtRestOnlyAfterItHasMovedAndThenEnoughQuietTicksInARow() {
        RestWatch watch = watch(3);
        assertFalse(watch.observe(at(0.5, 0.0)), "she moves first");
        assertFalse(watch.observe(at(0.0, 0.0)));
        assertFalse(watch.observe(at(0.0, 0.0)));
        assertTrue(watch.observe(at(0.0, 0.0)), "the third quiet tick in a row");
        assertTrue(watch.observe(at(0.05, 0.001)), "and it stays at rest while it stays quiet");
    }

    @Test
    void aBodyThatHasNotStartedIsNeverAtRestHoweverQuietItReads() {
        RestWatch watch = watch(3);
        // The engine has not taken the release yet: the speed, the spin and the pose are exactly what they were.
        for (int tick = 0; tick < 2_000; tick++) {
            assertFalse(watch.observe(placed(-21.23)), "tick " + tick + ": a frozen body is not a settled one");
        }
        assertFalse(watch.hasStarted());
    }

    @Test
    void aReleaseThatComesLateIsStillWaitedFor() {
        RestWatch watch = watch(3);
        for (int tick = 0; tick < 1_200; tick++) {
            assertFalse(watch.observe(placed(-21.23)), "frozen at tick " + tick);
        }
        // Then she drops fifteen metres, with a speed over the limit on the way.
        assertFalse(watch.observe(new Reading(1.4, 0.0, 0.0, -15.0, 0.0)));
        assertTrue(watch.hasStarted());
        assertFalse(watch.observe(placed(-5.81)), "one quiet tick is not three");
        assertFalse(watch.observe(placed(-5.81)));
        assertTrue(watch.observe(placed(-5.81)), "at rest at the new pose, not at the held one");
    }

    @Test
    void movingTwoCentimetresCountsAsStartedEvenIfNoSpeedWasSeen() {
        RestWatch watch = watch(1);
        assertFalse(watch.observe(placed(0.0)));
        assertFalse(watch.hasStarted());
        assertTrue(watch.observe(placed(0.02)), "displaced by the start distance, and quiet");
        assertTrue(watch.hasStarted());
        RestWatch less = watch(1);
        less.observe(placed(0.0));
        assertFalse(less.observe(placed(0.019)));
        assertFalse(less.hasStarted());
    }

    @Test
    void aShipTheEngineCannotBeAskedAboutIsNeverAtRestAndStartsTheCountAgain() {
        RestWatch watch = watch(2);
        watch.observe(at(0.5, 0.0));
        watch.observe(at(0.0, 0.0));
        assertFalse(watch.observe(null), "unreadable is not still");
        assertFalse(watch.observe(at(0.0, 0.0)), "the count began again");
        assertTrue(watch.observe(at(0.0, 0.0)));
    }

    @Test
    void aBounceStartsTheCountAgain() {
        RestWatch watch = watch(3);
        watch.observe(at(0.5, 0.0));
        watch.observe(at(0.0, 0.0));
        watch.observe(at(0.0, 0.0));
        assertFalse(watch.observe(at(0.22, 0.0125)), "the bounce measured on the Tempest's release");
        assertFalse(watch.observe(at(0.0, 0.0)));
        assertFalse(watch.observe(at(0.0, 0.0)));
        assertTrue(watch.observe(at(0.0, 0.0)));
    }

    @Test
    void eitherLimitBreaksTheRest() {
        RestWatch fast = watch(1);
        assertFalse(fast.observe(at(0.1, 0.0)), "at the speed limit is not under it");
        RestWatch turning = watch(1);
        assertFalse(turning.observe(at(0.0, 0.005)), "at the spin limit is not under it");
        RestWatch settled = watch(1);
        settled.observe(at(0.1, 0.0));
        assertTrue(settled.observe(at(0.099, 0.0049)));
    }

    @Test
    void theLimitsMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.0, 0.005, 1, 0.02));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.0, 1, 0.02));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 0, 0.02));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 1, 0.0));
    }
}
