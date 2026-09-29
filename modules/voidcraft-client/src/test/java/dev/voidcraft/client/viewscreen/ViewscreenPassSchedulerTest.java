package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083 D1: the hull-camera pass runs at a wall-clock rate — at most 20 pictures a second near and 8
 * beyond 16 m — at most once a frame with the two slots alternating, and halves its rate while it costs
 * more than 4 ms, never below 2 a second.
 */
class ViewscreenPassSchedulerTest {

    private static final long MS = 1_000_000L;
    private static final double NEAR = 6.0;
    private static final double FAR = 30.0;

    @Test
    @DisplayName("a near picture is rendered at most 20 times a second at 300 frames a second")
    void nearRate() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        int passes = run(scheduler, 300, 1, NEAR, false, 0.0, 1 * MS)[0];
        assertTrue(passes <= ViewscreenPassScheduler.NEAR_HZ + 1, "passes in a second: " + passes);
        assertTrue(passes >= ViewscreenPassScheduler.NEAR_HZ - 2, "and about 20: " + passes);
    }

    @Test
    @DisplayName("a distant picture at most 8 times a second, and only on every third frame")
    void distantRate() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        int passes = run(scheduler, 300, 1, FAR, false, 0.0, 1 * MS)[0];
        assertTrue(passes <= ViewscreenPassScheduler.DISTANT_HZ + 1, "passes in a second: " + passes);
        assertTrue(passes >= ViewscreenPassScheduler.DISTANT_HZ - 2, "and about 8: " + passes);
        scheduler.rendered(0, 0, 0L, 1 * MS);
        assertFalse(scheduler.due(0, 1, 1_000 * MS, FAR), "never on a frame between thirds");
        assertTrue(scheduler.due(0, 3, 1_000 * MS, FAR));
    }

    @Test
    @DisplayName("at most one pass a frame: two due slots alternate across frames")
    void oneAFrameAndAlternating() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        long frameNanos = 1_000_000_000L / 300L;
        int[] bySlot = new int[2];
        int previous = ViewscreenPassScheduler.NONE;
        int consecutiveSameSlot = 0;
        for (long frame = 0; frame < 300; frame++) {
            long now = frame * frameNanos;
            int slot = scheduler.pick(frame, now, true, NEAR, true, NEAR);
            if (slot == ViewscreenPassScheduler.NONE) {
                continue;
            }
            bySlot[slot]++;
            consecutiveSameSlot = slot == previous ? consecutiveSameSlot + 1 : 0;
            assertTrue(consecutiveSameSlot < 2, "a slot rendered twice running while the other waited, frame "
                    + frame);
            previous = slot;
            scheduler.rendered(slot, frame, now, 1 * MS);
        }
        assertTrue(Math.abs(bySlot[0] - bySlot[1]) <= 1, "fair: " + bySlot[0] + " and " + bySlot[1]);
        assertTrue(bySlot[0] + bySlot[1] <= 2 * ViewscreenPassScheduler.NEAR_HZ + 2, "each at its own rate");
        // Both new leases due in one frame: one now, the nearer, the other the next frame.
        ViewscreenPassScheduler fresh = new ViewscreenPassScheduler();
        assertEquals(1, fresh.pick(0, 0L, true, 20.0, true, 5.0));
        fresh.rendered(1, 0, 0L, 1 * MS);
        assertEquals(0, fresh.pick(1, 1L, true, 20.0, true, 5.0), "the other's first picture next frame");
    }

    @Test
    @DisplayName("a new lease's first picture is due at once and comes before an overdue refresh")
    void aNewLeaseFirst() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        scheduler.rendered(0, 0, 0L, 1 * MS);
        scheduler.rendered(1, 1, 0L, 1 * MS);
        scheduler.leased(1);
        assertEquals(1, scheduler.pick(2, 10_000 * MS, true, NEAR, true, FAR));
    }

    @Test
    @DisplayName("over a 4 ms p95 the rate halves, down to a floor of 2 a second; with headroom it rises again")
    void adaptiveHalvingAndTheFloor() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        assertEquals(20.0, scheduler.nearHz(), 1e-9);
        assertEquals(8.0, scheduler.distantHz(), 1e-9);
        double[] nearRates = new double[6];
        for (int step = 0; step < nearRates.length; step++) {
            window(scheduler, 9 * MS);
            nearRates[step] = scheduler.nearHz();
        }
        assertEquals(10.0, nearRates[0], 1e-9, "halved");
        assertEquals(5.0, nearRates[1], 1e-9);
        assertEquals(2.5, nearRates[2], 1e-9);
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, nearRates[3], 1e-9, "the floor");
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, nearRates[5], 1e-9, "and never below it");
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.distantHz(), 1e-9, "the distant rate too");
        assertEquals(9.0, scheduler.lastP95Ms(), 1e-9);
        // Between half the budget and the budget the rate holds.
        window(scheduler, 3 * MS);
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.nearHz(), 1e-9, "3 ms: holds");
        // Cheap passes: it climbs back to the full rate and no further.
        for (int step = 0; step < 6; step++) {
            window(scheduler, 1 * MS);
        }
        assertEquals(20.0, scheduler.nearHz(), 1e-9);
        assertEquals(1, scheduler.divisor());
    }

    @Test
    @DisplayName("an over-budget p95, not one slow pass, halves the rate")
    void oneSlowPassIsNotEnough() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        for (int pass = 0; pass < ViewscreenPassScheduler.WINDOW; pass++) {
            scheduler.rendered(0, pass * 3L, pass * 40 * MS, pass == 4 ? 50 * MS : 1 * MS);
        }
        assertEquals(20.0, scheduler.nearHz(), 1e-9, "one 50 ms outlier in twenty");
        assertEquals(1.0, scheduler.lastP95Ms(), 1e-9);
    }

    @Test
    @DisplayName("at a low rate a window closes after a second on five passes, so the floor comes in seconds")
    void aSlowRateStillAdjusts() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        long now = 0L;
        long frame = 0L;
        int steps = 0;
        while (scheduler.nearHz() > ViewscreenPassScheduler.FLOOR_HZ && steps < 1_000) {
            long interval = scheduler.interval(NEAR);
            now += interval;
            frame += 3;
            scheduler.rendered(0, frame, now, 30 * MS);
            steps++;
        }
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.nearHz(), 1e-9);
        assertTrue(now <= 6_000 * MS, "a 30 ms pass reaches the 2 Hz floor in " + now / MS + " ms");
    }

    @Test
    @DisplayName("while throttled, no two consecutive frames carry a pass")
    void throttledSkipsAFrame() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        window(scheduler, 9 * MS);
        assertTrue(scheduler.divisor() > 1);
        long now = clock + 100_000 * MS;
        scheduler.rendered(1, 998, now, 9 * MS);
        scheduler.rendered(0, 1_000, now, 9 * MS);
        assertEquals(ViewscreenPassScheduler.NONE, scheduler.pick(1_001, now + 1_000 * MS, true, NEAR, true, NEAR),
                "slot 1 is overdue, but the frame after a pass carries none");
        assertEquals(1, scheduler.pick(1_002, now + 1_000 * MS, true, NEAR, true, NEAR));
    }

    private long clock;
    private long frames;

    /** A full window of passes of one cost, 10 ms apart: exactly one adjustment. */
    private void window(ViewscreenPassScheduler scheduler, long passNanos) {
        for (int pass = 0; pass < ViewscreenPassScheduler.WINDOW; pass++) {
            clock += 10 * MS;
            frames += 3;
            scheduler.rendered(0, frames, clock, passNanos);
        }
    }

    /**
     * Runs a second of frames with one or two leased slots, rendering whatever the scheduler picks.
     *
     * @return passes by slot
     */
    private static int[] run(ViewscreenPassScheduler scheduler, int fps, int slots, double distance0,
            boolean second, double distance1, long passNanos) {
        long frameNanos = 1_000_000_000L / fps;
        int[] passes = new int[2];
        for (long frame = 0; frame < fps; frame++) {
            long now = frame * frameNanos;
            int slot = scheduler.pick(frame, now, slots > 0, distance0, second, distance1);
            if (slot != ViewscreenPassScheduler.NONE) {
                passes[slot]++;
                scheduler.rendered(slot, frame, now, passNanos);
            }
        }
        return passes;
    }
}
