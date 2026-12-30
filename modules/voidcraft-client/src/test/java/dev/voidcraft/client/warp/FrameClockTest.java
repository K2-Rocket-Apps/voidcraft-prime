package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** All of one picture is of one moment, and time never runs back. */
class FrameClockTest {

    private static final long MS = 1_000_000L;
    private long time = 5_000 * MS;
    private final FrameClock clock = new FrameClock(() -> time);

    @Test
    void everythingDrawnInAFrameHasTheSameTime() {
        clock.begin();
        long at = clock.now();
        time += 9 * MS;
        assertEquals(at, clock.now());
        time += 7 * MS;
        clock.begin();
        assertEquals(at + 16 * MS, clock.now());
    }

    @Test
    void outsideAFrameItIsTheRealTime() {
        assertEquals(time, clock.now());
        clock.begin();
        time += 2_000 * MS;
        clock.end();
        assertEquals(time, clock.now(), "a window that draws nothing is not stuck in the past");
    }

    @Test
    void itNeverRunsBack() {
        clock.begin();
        long last = clock.now();
        long[] steps = {3, 400, 1, 249, 251, 16, 0, 900, 2};
        for (int i = 0; i < 200; i++) {
            time += steps[i % steps.length] * MS;
            if (i % 3 == 0) {
                clock.begin();
            }
            if (i % 7 == 0) {
                clock.end();
            }
            long now = clock.now();
            assertTrue(now >= last, "back by " + (last - now) + " ns at " + i);
            last = now;
        }
    }

    @Test
    void whatIsLedNeverStepsAwayFromWhereItIsLed() {
        assertEquals(0, FrameClock.led(10 * MS, 4 * MS, 0.5), 0, "an older reading moves nothing");
        assertEquals(1 - Math.exp(-2), FrameClock.led(0, 1_000 * MS, 0.5), 1e-12);
    }

    /** However long a frame hangs, its last ship is drawn for the same moment as its first. */
    @Test
    void aFrameThatHangsIsStillOfOneMoment() {
        clock.begin();
        long at = clock.now();
        time += 1_900 * MS;
        assertEquals(at, clock.now());
    }
}
