package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** An outside watcher's clocks for the Movie's departure and arrival, from the server's events alone. */
class WarpSightingsTest {

    private static final long S = 1_000_000_000L;

    private static Warp.Event event(Warp.EventKind kind, double x) {
        return new Warp.Event(kind, x, 64, 0, 32f, 0f, 1f);
    }

    @Test
    void theSnapIsTheEndOfTheSpinUp() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, 0), 10 * S);
        assertEquals(-3.0, s.departureClock(10 * S), 1e-9);
        assertEquals(-1.0, s.departureClock(12 * S), 1e-9);
        assertTrue(s.spinUpSeen());
        assertFalse(s.departed());
        assertTrue(Double.isNaN(s.arrivalClock(12 * S)));
    }

    @Test
    void theDepartureJoinsItsSpinUpByWhereItHappened() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        WarpSightings.Sighting other = w.accept(event(Warp.EventKind.ENGAGE, 5000), 0);
        assertSame(s, w.accept(event(Warp.EventKind.DEPART, 10), 3 * S + S / 10));
        assertTrue(s.departed());
        assertFalse(other.departed());
        // The client's clock leads: the bow is held drawn, and the snap is when the server says she went.
        assertEquals(0, s.departureClock(3 * S + S / 10), 1e-9);
        assertEquals(0.5, s.departureClock(3 * S + S * 6 / 10), 1e-9);
    }

    @Test
    void someoneWhoStepsOffInTheSpinUpSeesTheRestOfItAndHerGoing() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.steppedOff(event(Warp.EventKind.ENGAGE, 0), -1.2, 5 * S);
        assertEquals(-1.2, s.departureClock(5 * S), 1e-6, "from where she had got to");
        assertSame(s, w.accept(event(Warp.EventKind.DEPART, 3), 6 * S + S / 5));
        // She is held just short of the snap until the server says she has gone, and goes on from there.
        assertEquals(0.5, s.departureClock(6 * S + S * 7 / 10), WarpVisuals.HELD_SECONDS + 1e-6);
        assertEquals(1, w.live(6 * S + S / 2).size(), "one ship, once");
    }

    @Test
    void someoneWhoLeavesHerAtTheLastMomentStillSeesHerGo() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.steppedOff(event(Warp.EventKind.ENGAGE, 0), -0.34, 5 * S);
        assertTrue(s.leftBehind());
        assertEquals(-WarpSightings.LAST_LOOK, s.departureClock(5 * S), 1e-6, "she is still in her place");
        w.accept(event(Warp.EventKind.DEPART, 0), 5 * S + S * 34 / 100);
        assertEquals(-0.86, s.departureClock(5 * S + S * 34 / 100), 1e-6, "her going is not cut short");
        assertEquals(0, s.departureClock(5 * S + S * 12 / 10), 1e-6);
        assertEquals(1, w.live(5 * S + S * 14 / 10).size());
    }

    @Test
    void aShipThatIsStillWaitingToGoIsHeldAtTheSnap() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        assertTrue(s.departureClock(11 * S) < 0, "nothing is thrown before she goes");
        assertEquals(1, w.live(11 * S).size());
        w.accept(event(Warp.EventKind.DEPART, 0), 12 * S);
        assertEquals(1, w.live(12 * S).size(), "the same ship, once");
        assertEquals(0.25, s.departureClock(12 * S + S / 4), 1e-9);
    }

    @Test
    void ofTwoShipsSideBySideTheOneThatIsStoodDownIsTheOneThatStays() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting first = w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        WarpSightings.Sighting second = w.accept(event(Warp.EventKind.ENGAGE, 60), 0);
        assertSame(second, w.accept(event(Warp.EventKind.CANCEL, 61), 2 * S));
        assertSame(first, w.accept(event(Warp.EventKind.DEPART, 1), 3 * S));
        assertTrue(first.departed());
        assertFalse(second.departed());
    }

    @Test
    void aServerThatWentEarlyMovesTheSnapUp() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        w.accept(event(Warp.EventKind.DEPART, 0), 2 * S);
        assertEquals(0.5, s.departureClock(2 * S + S / 2), 1e-9);
    }

    @Test
    void aDepartureWithNoSpinUpSeenSnapsWhenItComes() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.DEPART, 0), 4 * S);
        assertFalse(s.spinUpSeen());
        assertEquals(0, s.departureClock(4 * S), 1e-9);
        assertEquals(1, s.departureClock(5 * S), 1e-9);
    }

    @Test
    void theArrivalWaitsForHerHullThenPlaysFromWhenSheIsSeen() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ARRIVE, 0), 7 * S);
        assertTrue(s.waitingForHull());
        assertTrue(s.arrivalClock(7 * S) < -WarpMotion.ARRIVAL_LEAD, "nothing to see until she is here");
        s.hullSeen(8 * S);
        assertFalse(s.waitingForHull());
        assertEquals(-WarpMotion.ARRIVAL_LEAD, s.arrivalClock(8 * S), 1e-9);
        assertEquals(1 - WarpMotion.ARRIVAL_LEAD, s.arrivalClock(9 * S), 1e-9);
        // Seen again later changes nothing.
        s.hullSeen(9 * S);
        assertEquals(1 - WarpMotion.ARRIVAL_LEAD, s.arrivalClock(9 * S), 1e-9);
    }

    @Test
    void anArrivalWhoseHullNeverComesPlaysWithoutHer() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ARRIVE, 0), 0);
        long expired = (long) (WarpSightings.ARRIVAL_WAIT * S);
        assertEquals(-WarpMotion.ARRIVAL_LEAD, s.arrivalClock(expired), 1e-9);
        // Seen after it began to play: the clock is not wound back.
        s.hullSeen(expired + S);
        assertEquals(1 - WarpMotion.ARRIVAL_LEAD, s.arrivalClock(expired + S), 1e-9);
    }

    @Test
    void theArrivalIsSeenAThirdOfASecondBeforeSheStops() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ARRIVE, 0), 7 * S);
        s.hullSeen(7 * S);
        assertEquals(-WarpMotion.ARRIVAL_LEAD, s.arrivalClock(7 * S), 1e-9);
        assertTrue(s.arriving());
        assertFalse(s.emergency());
        assertTrue(Double.isNaN(s.departureClock(7 * S)));
        assertTrue(w.accept(event(Warp.EventKind.DROP_OUT, 0), 7 * S).emergency());
    }

    @Test
    void finishedSightingsAreForgotten() {
        WarpSightings w = new WarpSightings();
        w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        w.accept(event(Warp.EventKind.ARRIVE, 900), 2 * S).hullSeen(2 * S);
        assertEquals(2, w.live(2 * S).size());
        // The arrival is over; a spin-up whose departure was never told is let go in the end.
        assertEquals(1, w.live(10 * S).size());
        assertEquals(0, w.live(16 * S).size());
        WarpSightings.Sighting d = w.accept(event(Warp.EventKind.ENGAGE, 0), 20 * S);
        w.accept(event(Warp.EventKind.DEPART, 0), 23 * S);
        assertEquals(1, w.live(25 * S).size());
        assertTrue(d.departureClock(25 * S) < WarpSightings.DEPARTURE_AFTER);
        assertEquals(0, w.live(26 * S).size());
    }

    @Test
    void turbulenceIsNotASighting() {
        assertNull(new WarpSightings().accept(event(Warp.EventKind.TURBULENCE, 0), 0));
    }

    @Test
    void atMostSixteenAtOnce() {
        WarpSightings w = new WarpSightings();
        for (int i = 0; i < 20; i++) {
            w.accept(event(Warp.EventKind.ARRIVE, i * 1000), 0);
        }
        assertEquals(WarpSightings.MAX, w.live(0).size());
    }

    @Test
    void aSpinUpStoodDownRunsBackAndIsForgotten() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, 0), 0);
        double before = s.departureClock(2 * S);
        assertSame(s, w.accept(event(Warp.EventKind.CANCEL, 0), 2 * S));
        assertEquals(before, s.departureClock(2 * S), 1e-9, "no jump in the picture as it turns back");
        assertTrue(s.departureClock(2 * S + S / 2) < before);
        assertEquals(1, w.live(2 * S + S / 2).size());
        assertTrue(w.live(4 * S).isEmpty());
    }

    @Test
    void aCancelNobodySawTheSpinUpOfIsNothing() {
        assertNull(new WarpSightings().accept(event(Warp.EventKind.CANCEL, 0), 0));
    }
}
