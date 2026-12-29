package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * How long those who watch a ship go keep her hull (review, 2026-12-28): one length, 5 s, in every checkout and for
 * every way she goes, counted again from when her going is announced.
 */
class VsDepartureWatchTest {

    private static final long S = 1_000_000_000L;
    private static final long T = 1_000 * S;

    @Test
    void sheIsHeldFiveSecondsAndThenLetGo() {
        assertEquals(5 * S, VsDepartureWatch.HELD_NANOS);
        VsDepartureWatch.departing(901, T);
        assertTrue(VsDepartureWatch.holds(901, T));
        assertTrue(VsDepartureWatch.holds(901, T + 5 * S - 1));
        assertFalse(VsDepartureWatch.holds(901, T + 5 * S), "let go at five seconds");
        assertFalse(VsDepartureWatch.holds(902, T), "only the ship that went");
    }

    @Test
    void herGoingAnnouncedLaterHoldsHerFiveSecondsFromThen() {
        // Held when she is moved, and again when the move has settled and her going is told.
        VsDepartureWatch.departing(903, T);
        VsDepartureWatch.departing(903, T + 2 * S);
        assertTrue(VsDepartureWatch.holds(903, T + 6 * S));
        assertFalse(VsDepartureWatch.holds(903, T + 7 * S));
    }

    @Test
    void itCoversTheLongestGoingThereIsToSeePlusTheTimeToReachASlowClient() {
        // A transwarp's going is put back 3.0 s before her snap, and she is drawn 0.2 s after it.
        assertTrue(VsDepartureWatch.HELD_NANOS >= (long) ((3.0 + 0.2 + 1.5) * S));
    }
}
