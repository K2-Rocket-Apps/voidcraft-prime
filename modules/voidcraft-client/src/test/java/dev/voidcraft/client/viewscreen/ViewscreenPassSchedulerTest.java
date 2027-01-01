package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083 D1, as amended by ADR-0092: the hull-camera pass runs at a wall-clock rate — at most 20 pictures
 * a second near and 8 beyond 16 m — at most once a frame with the two slots alternating, and slows only as
 * far as keeps every leased picture's passes together under a tenth of the time, never below 2 a second.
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
    @DisplayName("the rate follows the pass's cost: a tenth of the time, down to a floor of 2 a second, and back")
    void theRateFollowsTheCost() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        assertEquals(20.0, scheduler.nearHz(), 1e-9);
        assertEquals(8.0, scheduler.distantHz(), 1e-9);
        window(scheduler, 5 * MS);
        assertEquals(20.0, scheduler.nearHz(), 1e-9, "5 ms at 20 a second is a tenth: the full rate");
        assertFalse(scheduler.throttled());
        window(scheduler, 8 * MS);
        assertEquals(12.5, scheduler.nearHz(), 1e-9, "8 ms: 12.5 a second");
        assertEquals(8.0, scheduler.distantHz(), 1e-9, "a distant picture is already slower than that");
        assertTrue(scheduler.throttled());
        window(scheduler, 20 * MS);
        assertEquals(5.0, scheduler.nearHz(), 1e-9, "20 ms: 5 a second");
        assertEquals(5.0, scheduler.distantHz(), 1e-9);
        window(scheduler, 100 * MS);
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.nearHz(), 1e-9, "100 ms: the floor");
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.distantHz(), 1e-9, "the distant rate too");
        assertEquals(100.0, scheduler.lastP95Ms(), 1e-9);
        assertEquals(100.0, scheduler.lastMeanMs(), 1e-9);
        // Cheap passes: straight back to the full rate and no further.
        window(scheduler, 1 * MS);
        assertEquals(20.0, scheduler.nearHz(), 1e-9);
        assertFalse(scheduler.throttled());
    }

    @Test
    void changingWorkTargetRecalculatesTheCurrentRate() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        window(scheduler, 8 * MS);
        assertEquals(12.5, scheduler.nearHz(), 1e-9);
        scheduler.pick(1, clock, true, NEAR, true, NEAR);
        assertEquals(6.25, scheduler.nearHz(), 1e-9);
        scheduler.setSharePercent(5);
        assertEquals(3.125, scheduler.nearHz(), 1e-9);
        scheduler.pick(2, clock, true, NEAR, false, 0);
        assertEquals(6.25, scheduler.nearHz(), 1e-9);
        scheduler.setSharePercent(10);
        assertEquals(12.5, scheduler.nearHz(), 1e-9);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> scheduler.setSharePercent(0));
    }

    @Test
    @DisplayName("the owner's case: a 6 ms pass keeps the picture at 16 a second, where a 4 ms p95 rule gave 2")
    void aPassDearerThanFourMillisecondsIsNotSentToTheFloor() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        // Five seconds at 144 frames a second, every pass 6 ms; count the last second's pictures.
        long frameNanos = 1_000_000_000L / 144L;
        int lastSecond = 0;
        for (long frame = 0; frame < 5 * 144; frame++) {
            long now = frame * frameNanos;
            int slot = scheduler.pick(frame, now, true, NEAR, false, 0.0);
            if (slot != ViewscreenPassScheduler.NONE) {
                scheduler.rendered(slot, frame, now, 6 * MS);
                if (frame >= 4 * 144) {
                    lastSecond++;
                }
            }
        }
        assertTrue(scheduler.nearHz() >= 16.0, "near: " + scheduler.nearHz());
        assertTrue(lastSecond >= 15, "pictures in a second at 144 frames a second: " + lastSecond);
        assertTrue(lastSecond * 6 <= 1_000 * ViewscreenPassScheduler.SHARE_PERCENT / 100 + 6,
                "and they take no more than a tenth of it: " + lastSecond * 6 + " ms");
    }

    @Test
    @DisplayName("two leased pictures share the tenth: each refreshes half as often as one alone")
    void twoPicturesShareTheBudget() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        scheduler.pick(0, 0L, true, NEAR, true, NEAR);
        window(scheduler, 5 * MS);
        assertEquals(10.0, scheduler.nearHz(), 1e-9, "5 ms, two pictures: 10 a second each");
        scheduler.pick(1, 1L, true, NEAR, false, 0.0);
        window(scheduler, 5 * MS);
        assertEquals(20.0, scheduler.nearHz(), 1e-9, "one picture again: 20");
    }

    @Test
    @DisplayName("one slow pass among twenty is its share of the mean, not the rate's undoing")
    void oneSlowPassIsNotEnough() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        for (int pass = 0; pass < ViewscreenPassScheduler.WINDOW; pass++) {
            scheduler.rendered(0, pass * 3L, pass * 40 * MS, pass == 4 ? 50 * MS : 1 * MS);
        }
        assertEquals(20.0, scheduler.nearHz(), 1e-9, "one 50 ms outlier in twenty");
        assertEquals(1.0, scheduler.lastP95Ms(), 1e-9);
    }

    @Test
    @DisplayName("at a low rate a window closes after a second on five passes, so a dear pass slows it in a second")
    void aSlowRateStillAdjusts() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        long now = 0L;
        long frame = 0L;
        int steps = 0;
        while (scheduler.nearHz() > ViewscreenPassScheduler.FLOOR_HZ && steps < 1_000) {
            long interval = scheduler.interval(NEAR);
            now += interval;
            frame += 3;
            scheduler.rendered(0, frame, now, 60 * MS);
            steps++;
        }
        assertEquals(ViewscreenPassScheduler.FLOOR_HZ, scheduler.nearHz(), 1e-9);
        assertTrue(now <= 2_000 * MS, "a 60 ms pass reaches the 2 Hz floor in " + now / MS + " ms");
    }

    @Test
    @DisplayName("while throttled, no two consecutive frames carry a pass")
    void throttledSkipsAFrame() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        window(scheduler, 9 * MS);
        assertTrue(scheduler.throttled());
        long now = clock + 100_000 * MS;
        scheduler.rendered(1, 998, now, 9 * MS);
        scheduler.rendered(0, 1_000, now, 9 * MS);
        assertEquals(ViewscreenPassScheduler.NONE, scheduler.pick(1_001, now + 1_000 * MS, true, NEAR, true, NEAR),
                "slot 1 is overdue, but the frame after a pass carries none");
        assertEquals(1, scheduler.pick(1_002, now + 1_000 * MS, true, NEAR, true, NEAR));
    }

    @Test
    @DisplayName("live (a warp), the picture is drawn every frame, near or distant, both in one frame")
    void liveEveryFrame() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        scheduler.setLive(true);
        assertEquals(240, run(scheduler, 240, 1, FAR, false, 0.0, 1 * MS)[0], "1 ms passes at 240 frames a second");
        scheduler.reset();
        scheduler.setLive(true);
        assertEquals(60, run(scheduler, 60, 1, NEAR, false, 0.0, 8 * MS)[0], "8 ms passes at 60 frames a second");
        long now = 10_000 * MS;
        scheduler.reset();
        scheduler.setLive(true);
        scheduler.rendered(0, 1, now, 1 * MS);
        scheduler.rendered(1, 1, now, 1 * MS);
        int first = scheduler.pick(2, now + 5 * MS, true, NEAR, true, NEAR);
        scheduler.rendered(first, 2, now + 5 * MS, 1 * MS);
        assertEquals(1 - first, scheduler.pick(2, now + 5 * MS, true, NEAR, true, NEAR), "the other, the same frame");
        scheduler.rendered(1 - first, 2, now + 5 * MS, 1 * MS);
        assertEquals(ViewscreenPassScheduler.NONE, scheduler.pick(2, now + 5 * MS, true, NEAR, true, NEAR));
    }

    @Test
    @DisplayName("live, a dear pass still takes no more than half the time, and the caps come back after")
    void liveKeepsAShare() {
        ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
        scheduler.setLive(true);
        window(scheduler, 20 * MS);
        assertEquals(25.0, scheduler.nearHz(), 1e-9, "20 ms passes: 25 a second");
        scheduler.setLive(false);
        assertEquals(5.0, scheduler.nearHz(), 1e-9, "as before the warp");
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

    @Test
    void aJumpAndADropEachInvalidateBothPicturesOnceEvenWhenTheGpuIsBusy() {
        for (boolean live : new boolean[] {false, true}) {
            ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
            for (int pass = 0; pass < 2 * ViewscreenPassScheduler.WINDOW; pass++) {
                scheduler.rendered(pass % 2, pass, pass * 10 * MS, 60 * MS);
            }
            scheduler.setLive(live);
            long frame = 2 * ViewscreenPassScheduler.WINDOW;
            long now = frame * 10 * MS;
            assertEquals(ViewscreenPassScheduler.NONE, scheduler.pick(frame, now, true, FAR, true, NEAR));
            for (boolean warp : new boolean[] {true, false}) {
                scheduler.warpSky(warp);
                assertEquals(1, scheduler.pick(frame, now, true, FAR, true, NEAR));
                scheduler.rendered(1, frame++, now, 60 * MS);
                scheduler.warpSky(warp);
                assertEquals(0, scheduler.pick(frame, now + MS, true, FAR, true, NEAR));
                scheduler.rendered(0, frame++, now + MS, 60 * MS);
                now += 2 * MS;
                scheduler.warpSky(warp);
                assertEquals(ViewscreenPassScheduler.NONE, scheduler.pick(frame, now, true, FAR, true, NEAR));
            }
        }
    }
}
