package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void someoneWhoStepsOffInTheSpinUpSeesTheRestOfItAndHerGoing(Warp.Kind way) {
        double look = WarpSightings.lastLook(way);
        long told = 5 * S + (long) (look * S) + S / 5;
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.steppedOff(event(Warp.EventKind.ENGAGE, way), -look, 5 * S);
        assertEquals(-look, s.departureClock(5 * S), 1e-6, "from where she had got to");
        assertSame(s, w.accept(new Warp.Event(Warp.EventKind.DEPART, 3, 64, 0, 32f, 0f, 1f, way), told));
        // She is held just short of the snap until the server says she has gone, and goes on from there.
        assertEquals(0.5, s.departureClock(told + S / 2), WarpVisuals.HELD_SECONDS + 1e-6);
        assertEquals(1, w.live(told + S / 10).size(), "one ship, once");
    }

    private static Warp.Event event(Warp.EventKind kind, Warp.Kind way) {
        return new Warp.Event(kind, 0, 64, 0, 32f, 0f, 1f, way);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void someoneWhoLeavesHerAtTheLastMomentStillSeesHerGo(Warp.Kind way) {
        double look = WarpSightings.lastLook(way);
        long snap = 5 * S + (long) (look * S);
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.steppedOff(event(Warp.EventKind.ENGAGE, way), -0.34, 5 * S);
        assertTrue(s.leftBehind());
        assertEquals(-look, s.departureClock(5 * S), 1e-6, "she is still in her place");
        w.accept(event(Warp.EventKind.DEPART, way), 5 * S + S * 34 / 100);
        assertEquals(0.34 - look, s.departureClock(5 * S + S * 34 / 100), 1e-6, "her going is not cut short");
        assertEquals(0, s.departureClock(snap), 1e-6);
        assertEquals(1, w.live(snap + S / 5).size());
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void herLastLookIsWithinHerSpinUpAndOneWhoLeavesEarlierIsNotPutBack(Warp.Kind way) {
        double spinUp = WarpVisuals.spinUpSeconds(way);
        double look = WarpSightings.lastLook(way);
        assertTrue(look > 0 && look < spinUp, () -> way + " " + look);
        double early = -(look + spinUp) / 2;
        WarpSightings.Sighting s = new WarpSightings().steppedOff(event(Warp.EventKind.ENGAGE, way), early, 5 * S);
        assertEquals(early, s.departureClock(5 * S), 1e-6, "she is seen from where she had got to");
        WarpSightings.Sighting unknown = new WarpSightings().steppedOff(event(Warp.EventKind.ENGAGE, way), Double.NaN,
                5 * S);
        assertEquals(-look, unknown.departureClock(5 * S), 1e-6, "not known: taken to be about to go");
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
    void twoOpeningsSideBySideBurstForTheNearestArrival() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting first = w.accept(transwarp(Warp.EventKind.OPENING), 0);
        WarpSightings.Sighting second = w.accept(new Warp.Event(Warp.EventKind.OPENING, 30, 64, 0,
                32f, 0f, 1f, Warp.Kind.TRANSWARP), S);
        assertSame(second, w.accept(new Warp.Event(Warp.EventKind.ARRIVE, 29, 64, 0,
                32f, 0f, 1f, Warp.Kind.TRANSWARP), 3 * S));
        assertSame(first, w.accept(transwarp(Warp.EventKind.ARRIVE), 4 * S));
    }

    @Test
    void anOrdinaryArrivalCannotUseATranswarpOpening() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting opening = w.accept(transwarp(Warp.EventKind.OPENING), 0);
        w.accept(event(Warp.EventKind.ARRIVE, 1), S);
        assertSame(opening, w.accept(transwarp(Warp.EventKind.ARRIVE), 2 * S));
    }

    @ParameterizedTest
    @EnumSource(value = Warp.Kind.class, names = {"TRANSWARP", "RIPTIDE"})
    void emergencyFallbackKeepsTheSpinUpOfTheShipAtTheSamePoint(Warp.Kind drive) {
        WarpSightings watch = new WarpSightings();
        var spin = watch.accept(new Warp.Event(Warp.EventKind.ENGAGE, 0, 64, 0, 32f, 0f, 1f, drive), 0);
        assertSame(spin, watch.accept(event(Warp.EventKind.DEPART, 0), 3 * S));
    }

    @Test
    void aNormalShipDepartingNearbyCannotTakeAnotherDrivesSpinUp() {
        WarpSightings watch = new WarpSightings();
        var spin = watch.accept(transwarp(Warp.EventKind.ENGAGE), 0);
        watch.accept(event(Warp.EventKind.DEPART, 3), S);
        assertFalse(spin.departed());
    }

    @Test
    void aDepartureKeepsItsOwnDriveWhenTheSpinUpsOverlap() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting first = w.accept(transwarp(Warp.EventKind.ENGAGE), 0);
        WarpSightings.Sighting second = w.accept(event(Warp.EventKind.ENGAGE, 3), 0);
        assertSame(second, w.accept(event(Warp.EventKind.DEPART, 0), 3 * S));
        assertSame(first, w.accept(transwarp(Warp.EventKind.DEPART), 4 * S));
    }

    @Test
    void aWayOutSeenToCrackBurstsWhenHerHullIsHere() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(transwarp(Warp.EventKind.OPENING), 10 * S);
        assertEquals(-TranswarpMotion.OPENING_SECONDS, s.arrivalClock(10 * S), 1e-9);
        assertEquals(-TranswarpMotion.BURST_SECONDS, s.arrivalClock(13 * S), 1e-9, "it waits for her");
        assertSame(s, w.accept(transwarp(Warp.EventKind.ARRIVE), 13 * S));
        assertTrue(s.waitingForHull());
        assertEquals(-TranswarpMotion.BURST_SECONDS, s.arrivalClock(13 * S + S / 2), 1e-9);
        s.hullSeen(13 * S + S / 2);
        assertEquals(-TranswarpMotion.BURST_SECONDS, s.arrivalClock(13 * S + S / 2), 1e-9, "no jump in the picture");
        assertEquals(1 - TranswarpMotion.BURST_SECONDS, s.arrivalClock(14 * S + S / 2), 1e-9);
        assertEquals(1, w.live(18 * S).size());
        assertTrue(w.live(20 * S).isEmpty());
    }

    @Test
    void aWayOutBurstsWithoutHerWhenHerHullIsLate() {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(transwarp(Warp.EventKind.OPENING), 0);
        w.accept(transwarp(Warp.EventKind.ARRIVE), 2 * S);
        double begun = s.arrivalClock(4 * S);
        assertEquals(0.5 - TranswarpMotion.BURST_SECONDS, begun, 1e-9);
        s.hullSeen(4 * S);
        assertEquals(begun, s.arrivalClock(4 * S), 1e-9, "it goes on from where it is");
    }

    @Test
    void aWayOutNobodyComesOutOfIsForgotten() {
        WarpSightings w = new WarpSightings();
        w.accept(transwarp(Warp.EventKind.OPENING), 0);
        assertEquals(1, w.live(7 * S).size());
        assertTrue(w.live(9 * S).isEmpty());
    }

    @Test
    void transwarpHasItsOwnLongerSpinUp() {
        WarpSightings.Sighting s = new WarpSightings().accept(transwarp(Warp.EventKind.ENGAGE), 0);
        assertEquals(-TranswarpMotion.SPIN_UP_SECONDS, s.departureClock(0), 1e-9);
    }

    private static Warp.Event transwarp(Warp.EventKind kind) {
        return new Warp.Event(kind, 0, 64, 0, 32f, 0f, 1f, Warp.Kind.TRANSWARP);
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

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aSpinUpStoodDownRunsBackAndIsForgotten(Warp.Kind way) {
        WarpSightings w = new WarpSightings();
        WarpSightings.Sighting s = w.accept(event(Warp.EventKind.ENGAGE, way), 0);
        double before = s.departureClock(2 * S);
        assertEquals(2 - WarpVisuals.spinUpSeconds(way), before, 1e-6);
        assertSame(s, w.accept(event(Warp.EventKind.CANCEL, way), 2 * S));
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
