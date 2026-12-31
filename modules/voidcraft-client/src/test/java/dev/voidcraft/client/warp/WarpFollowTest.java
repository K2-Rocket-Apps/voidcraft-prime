package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpFollow.Said;
import dev.voidcraft.model.warp.Warp.State;
import org.junit.jupiter.api.Test;

/** Two ships near each other: each crew's picture, sound and strip are their own ship's. */
class WarpFollowTest {

    private static final long FIRST = 7;
    private static final long SECOND = 8;

    @Test
    void theShipTheyBoardTakesOverFromTheOneTheyLeftCharging() {
        WarpFollow f = new WarpFollow();
        assertEquals(Said.BOARDED, f.hear(FIRST, State.CHARGING, FIRST));
        assertEquals(Said.HERS, f.hear(FIRST, State.CHARGING, FIRST));
        assertEquals(Said.BOARDED, f.hear(SECOND, State.CHARGING, SECOND));
        assertEquals(Said.HERS, f.hear(SECOND, State.READY, SECOND));
        assertEquals(Said.OTHER, f.hear(FIRST, State.READY, SECOND), "the first goes on without them");
    }

    @Test
    void anIdleRecordNeverTakesOverFromABusyShip() {
        // Seen in review: following one in transit, briefly aboard nothing, another ship's closing IDLE took over, and
        // the next record of their own ship counted as boarding her again and restarted the picture.
        WarpFollow f = new WarpFollow();
        f.hear(FIRST, State.TRANSIT, FIRST);
        assertEquals(Said.OTHER, f.hear(SECOND, State.IDLE, null));
        assertEquals(Said.OTHER, f.hear(SECOND, State.QUARANTINED, null));
        assertEquals(Said.HERS, f.hear(FIRST, State.TRANSIT, null), "still theirs, not boarded again");
    }

    @Test
    void outsideBothTheBusyOneIsKeptUntilTheServerLetsThemGo() {
        WarpFollow f = new WarpFollow();
        f.hear(FIRST, State.TRANSIT, FIRST);
        assertEquals(Said.OTHER, f.hear(SECOND, State.READY, null));
        assertFalse(f.released(SECOND), "another ship's release is nothing to them");
        assertEquals(FIRST, f.ship());
        assertTrue(f.released(FIRST));
        assertEquals(-1, f.ship());
        assertEquals(Said.BOARDED, f.hear(SECOND, State.READY, null));
    }

    @Test
    void aShipAtRestIsLeftForABusyOneTheyAreTold() {
        WarpFollow f = new WarpFollow();
        f.hear(FIRST, State.IDLE, null);
        assertEquals(Said.OTHER, f.hear(SECOND, State.IDLE, null), "rest for rest: the first is kept");
        assertEquals(Said.BOARDED, f.hear(SECOND, State.CHARGING, null));
    }

    @Test
    void aBusyShipNotHeardOfForEightServerSecondsLapsesButClientTicksAloneNeverDo() {
        WarpFollow f = new WarpFollow();
        f.hear(FIRST, State.TRANSIT, FIRST);
        for (int i = 0; i < 10_000; i++) {
            assertFalse(f.lapsed(), "a stalled or paused server sends no seconds: nothing lapses");
        }
        for (int i = 0; i < WarpFollow.LEASE_SECONDS; i++) {
            f.serverSecond();
            assertFalse(f.lapsed());
        }
        f.hear(FIRST, State.TRANSIT, FIRST);
        for (int i = 0; i < WarpFollow.LEASE_SECONDS; i++) {
            f.serverSecond();
            assertFalse(f.lapsed(), "a record renews it");
        }
        f.serverSecond();
        assertTrue(f.lapsed());
        assertEquals(-1, f.ship());
        assertFalse(f.lapsed(), "lapses once");
    }

    @Test
    void aDriveAtRestNeverLapses() {
        WarpFollow f = new WarpFollow();
        f.hear(FIRST, State.IDLE, FIRST);
        for (int i = 0; i < 10_000; i++) {
            f.serverSecond();
            assertFalse(f.lapsed());
        }
    }
}
