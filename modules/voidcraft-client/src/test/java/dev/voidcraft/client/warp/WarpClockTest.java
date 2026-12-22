package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** ADR-0171 Amendment 7: a paused game's server sends nothing, so that time is not silence. */
class WarpClockTest {

    private static final long S = 1_000_000_000L;

    @Test
    void itRunsWithTheMonotonicClockWhileTheGameRuns() {
        WarpClock clock = new WarpClock();
        // System.nanoTime() starts anywhere, below zero included.
        long start = clock.read(-5 * S, false);
        assertEquals(2 * S, clock.read(-3 * S, false) - start);
        assertEquals(9 * S, clock.read(4 * S, false) - start);
    }

    @Test
    void itStandsStillWhileTheGameIsPausedAndGoesOnFromThereAfter() {
        WarpClock clock = new WarpClock();
        long start = clock.read(0, false);
        long paused = clock.read(S, true);
        assertEquals(S, paused - start, "the time until the pause was seen has passed");
        assertEquals(paused, clock.read(30 * S, true));
        assertEquals(paused, clock.read(60 * S, true));
        assertEquals(paused, clock.read(61 * S, false), "the first look after the menu closes");
        assertEquals(paused + 2 * S, clock.read(63 * S, false));
        assertEquals(paused + 2 * S, clock.read(63 * S, true));
        assertEquals(paused + 2 * S, clock.read(70 * S, false), "a second pause counts too");
    }
}
