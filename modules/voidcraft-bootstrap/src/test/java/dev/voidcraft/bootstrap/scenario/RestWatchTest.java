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

    private static final long SECOND = 1_000_000_000L;

    /** A clock the test sets, so a stall's replayed ticks and a real stretch of quiet can be told apart. */
    private static final class Clock implements java.util.function.LongSupplier {
        long now;

        @Override
        public long getAsLong() {
            return now;
        }
    }

    private final Clock clock = new Clock();

    /** A watch that wants {@code ticks} quiet ticks and, as the server's does, three quiet seconds of the clock. */
    private RestWatch watch(int ticks) {
        return new RestWatch(0.1, 0.005, ticks, 0.02, 0L, clock);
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
    void ticksReplayedByAServerThatFellBehindAreNotQuiet() {
        // 496 ticks run back to back in no time at all while the physics thread has not stepped: every one reads
        // the instant at the top of a swing, when the rocking hull's speed is nearly nothing.
        RestWatch watch = new RestWatch(0.1, 0.005, 60, 0.02, 3 * SECOND, clock);
        watch.observe(at(0.5, 0.0));
        for (int tick = 0; tick < 496; tick++) {
            assertFalse(watch.observe(at(0.0, 0.0)), "replayed tick " + tick + " at the same instant");
        }
        // Real time passes, and she is still quiet: now it counts.
        clock.now += 2 * SECOND;
        assertFalse(watch.observe(at(0.0, 0.0)), "two seconds is not three");
        clock.now += 2 * SECOND;
        assertTrue(watch.observe(at(0.0, 0.0)), "four seconds of quiet, and more than sixty ticks of it");
    }

    @Test
    void aSwingAfterTheReplayStartsTheQuietAgain() {
        RestWatch watch = new RestWatch(0.1, 0.005, 3, 0.02, 3 * SECOND, clock);
        watch.observe(at(0.5, 0.0));
        for (int tick = 0; tick < 100; tick++) {
            watch.observe(at(0.0, 0.0));
        }
        clock.now += 5 * SECOND;
        assertFalse(watch.observe(at(0.8, 0.0)), "she is swinging again: the clock for the quiet starts over");
        assertFalse(watch.observe(at(0.0, 0.0)));
        clock.now += 2 * SECOND;
        assertFalse(watch.observe(at(0.0, 0.0)), "two seconds since the swing");
        clock.now += 2 * SECOND;
        assertTrue(watch.observe(at(0.0, 0.0)));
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
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.0, 0.005, 1, 0.02, 0L, clock));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.0, 1, 0.02, 0L, clock));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 0, 0.02, 0L, clock));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 1, 0.0, 0L, clock));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 1, 0.02, -1L, clock));
    }
}
