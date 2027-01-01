package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Issue #43, ADR-0171 D9: every warp visual amount follows the server's records and the clock, and nothing else. */
class WarpVisualsTest {

    private static final long S = 1_000_000_000L;

    private static Warp.Progress at(State state, int permille, DropCause cause) {
        return new Warp.Progress(1, state, Refusal.NONE, cause, "Sol", "Alpha Centauri", 1000, 300, permille, 200,
                true, 0.6f, -0.8f, List.of());
    }

    @Test
    void theStripCallsHerDriveByItsName() {
        assertEquals("TRANSWARP  Sol → Alpha Centauri", headline(Warp.Kind.TRANSWARP, State.TRANSIT));
        assertEquals("RIPTIDE FIELD READY  Sol → Alpha Centauri", headline(Warp.Kind.RIPTIDE, State.READY));
        assertEquals("DROPPING OUT OF RIPTIDE", headline(Warp.Kind.RIPTIDE, State.ARRIVING));
        assertEquals("CHARGING TRANSWARP FIELD  Sol → Alpha Centauri", headline(Warp.Kind.TRANSWARP, State.CHARGING));
        assertEquals("WARP FIELD READY  Sol → Alpha Centauri", headline(Warp.Kind.NORMAL, State.READY));
        assertEquals("WARP COILS VENTING", headline(Warp.Kind.TRANSWARP, State.COOLDOWN), "the coils are warp coils");
    }

    @Test
    void aPlaceKeepsItsOwnName() {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(1, State.ENGAGING, Refusal.NONE, DropCause.NONE, "WARP GATE", "Vega", 1000, 300, 0,
                200, true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, Warp.Kind.TRANSWARP, 0, 0,
                1), 0);
        assertEquals("ENGAGING  WARP GATE → Vega", v.headline());
    }

    @Test
    void aMoveThatWaitsForItsGroundSaysSoInPlaceOfItsTimes() {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(1, State.ARRIVING, Refusal.NONE, DropCause.NONE, "Sol", "Vega", 1000, 300, 1000,
                200, true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, Warp.Kind.NORMAL, 0, 0,
                1, Warp.Waiting.DESTINATION_LOADING), 0);
        assertEquals("waiting for the destination to load", v.detail());
        assertEquals("DROPPING OUT OF WARP", v.headline(), "what she is doing is still said");
    }

    private static String headline(Warp.Kind kind, State state) {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(1, state, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 300, 0, 200,
                true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, kind, 0, 0, 1), 0);
        return v.headline();
    }

    @Test
    void spinUpStretchesTheStarsThenTheBubbleFlashesAndTheTunnelOpens() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING, 0, DropCause.NONE), 0);
        assertEquals(0.5, v.stretch(S * 3 / 2, false), 1e-9);
        assertEquals(0, v.stretch(S, true), "reduced motion: no stretch");
        assertEquals(0, v.tunnel(S));
        v.accept(at(State.TRANSIT, 0, DropCause.NONE), 3 * S);
        assertEquals(1, v.flash(3 * S, false), 1e-9);
        assertEquals(0, v.flash(3 * S, true), "reduced flash: none");
        assertEquals(1, v.tunnel(3 * S + WarpVisuals.OPEN_NANOS));
        assertEquals("WARP  Sol → Alpha Centauri", v.headline());
        assertTrue(v.detail().contains("arrival in 0:10"));
    }

    @Test
    void anOldTripsRecordIsRefusedAndSaysSo() {
        WarpVisuals v = new WarpVisuals();
        Warp.Progress second = new Warp.Progress(2, State.CHARGING, Refusal.NONE, DropCause.NONE, "Sol", "Vega", 390, 0,
                0, 0, false, 0.6f, -0.8f, List.of());
        assertTrue(v.accept(second, 0));
        assertEquals(false, v.accept(at(State.READY, 0, DropCause.NONE), S), "nothing may sound for it");
        assertEquals(State.CHARGING, v.current().state());
        assertTrue(v.accept(Warp.Progress.idle(), 2 * S), "a drive at rest is always believed");
    }

    @Test
    void dropOutCollapsesTheTunnelWithARedFlashForAnEmergency() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 400, DropCause.NONE), 0);
        v.accept(at(State.DROPPING_OUT, 400, DropCause.POWER_LOST), 5 * S);
        assertTrue(v.flashRed());
        assertTrue(v.tunnel(5 * S + WarpVisuals.COLLAPSE_NANOS / 2) > 0.4);
        assertEquals(0, v.tunnel(5 * S + WarpVisuals.COLLAPSE_NANOS));
        assertEquals("EMERGENCY DROP OUT", v.headline());
        assertTrue(v.detail().contains("the coils lost power"));
    }

    @Test
    void theCollapseThrowsAShockThatFadesWithTheTunnel() {
        WarpVisuals v = new WarpVisuals();
        assertEquals(0, v.exitShock(0), "no shock before a tunnel");
        v.accept(at(State.TRANSIT, 900, DropCause.NONE), 0);
        assertEquals(0, v.exitShock(S), "none while she is in the tunnel");
        v.accept(at(State.ARRIVING, 1000, DropCause.NONE), 2 * S);
        assertEquals(1, v.exitShock(2 * S), 1e-9);
        assertEquals(0.5, v.exitShock(2 * S + WarpVisuals.COLLAPSE_NANOS / 2), 1e-9);
        assertEquals(0, v.exitShock(2 * S + WarpVisuals.COLLAPSE_NANOS));
        v.end(2 * S);
        assertEquals(0, v.exitShock(2 * S + 1), "forgotten on a disconnect");
    }

    @Test
    void theWayOfATripThatIsOverIsForgottenWithIt() {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(1, State.ENGAGING, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 0,
                0, 0, true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, Warp.Kind.TRANSWARP), 0);
        assertEquals(Warp.Kind.TRANSWARP, v.way());
        assertEquals(Warp.Kind.TRANSWARP, v.end(S).way(), "the trip that ends is handed back as it was");
        assertEquals(Warp.Kind.NORMAL, v.way(), "a release or a disconnect forgets it");
    }

    /**
     * Round 5 (2026-12-28, {@code bugs9/{riptide,transwarp}-up-early.mp4}): one who flew off her in her spin-up saw a
     * transwarp or a Riptide go with normal warp's bubble and net, because the step-off forgot the trip and only then
     * asked which way she went. What a trip was is taken from the trip {@link WarpVisuals#end} hands back, and the
     * sighting made from it goes by her own way, for every way.
     */
    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void oneWhoStepsOffInHerSpinUpSeesHerGoByHerOwnWay(Warp.Kind kind) {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(7, State.ENGAGING, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 0,
                0, 0, true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, kind), 0);
        WarpVisuals.Ended trip = v.end(S);
        assertEquals(kind, trip.way(), "the way she went");
        assertEquals(7, trip.request(), "the trip they left");
        assertEquals(1 - WarpVisuals.spinUpSeconds(kind), trip.clock(), 1e-9, "where her spin-up had got to");
        assertArrayEquals(new double[] {0.6, -0.8}, trip.heading().orElseThrow(), 1e-6, "her lane");
        assertEquals(State.IDLE, v.current().state(), "and the visuals hold no trip after it");
        assertTrue(Double.isNaN(v.snapClock(S)), "no spin-up is drawn for them any longer");

        double[] lane = trip.heading().orElseThrow();
        WarpSightings.Sighting seen = new WarpSightings().steppedOff(new Warp.Event(Warp.EventKind.ENGAGE, 0, 64, 0,
                12, (float) lane[0], (float) lane[1], trip.way()), trip.clock(), S);
        assertEquals(kind, seen.event().way(), "she is seen going by her own way");
        assertEquals(switch (kind) {
            case NORMAL -> WarpSightings.DEPARTURE_AFTER;
            case TRANSWARP -> TranswarpMotion.DEPARTURE_SECONDS;
            case RIPTIDE -> RiptideMotion.DEPARTURE_SECONDS;
        }, seen.after(), 1e-9, "and for as long as her way is drawn");
    }

    /** ADR-0171 Amendment 5: an emergency warp is named for what it is on the strip. */
    @Test
    void anEmergencyWarpSaysSo() {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(1, State.VALIDATING, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 0, 0,
                0, 0, false, 0.6f, -0.8f, List.of(), true, 4, 3, Refusal.NONE,
                List.of(Refusal.NOT_CONFIRMED, Refusal.COIL_DAMAGED)), 0);
        assertTrue(v.emergency());
        assertEquals("EMERGENCY WARP AUTHORIZED  Sol → Alpha Centauri", v.headline());
        assertEquals("checking what she has left: 3 of 4 coils working", v.detail());
        v.accept(new Warp.Progress(1, State.READY, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 0,
                0, 0, false, 0.6f, -0.8f, List.of(), true, 4, 3, Refusal.NONE, List.of(Refusal.NOT_CONFIRMED)), S);
        assertEquals("Engineering confirmation overridden. ENGAGE when ready.", v.detail());
        v.accept(new Warp.Progress(1, State.TRANSIT, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 0, 0,
                100, 200, false, 0.6f, -0.8f, List.of(), true, 4, 3, Refusal.NONE, List.of()), 2 * S);
        assertEquals("EMERGENCY WARP  Sol → Alpha Centauri", v.headline());
        v.accept(at(State.TRANSIT, 0, DropCause.NONE), 3 * S);
        assertTrue(!v.emergency(), "an ordinary warp is not");
        assertEquals("a warp coil working", WarpVisuals.checkLabel(Refusal.NO_FUNCTIONAL_COIL, true));
        assertEquals("ship condition", WarpVisuals.checkLabel(Refusal.MISSION_KILLED, true));
    }

    @Test
    void anArrivalFlashesWhite() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 900, DropCause.NONE), 0);
        v.accept(at(State.ARRIVING, 1000, DropCause.NONE), S);
        assertTrue(!v.flashRed());
    }

    @Test
    void serverTimeKeepsTheTunnelAliveDuringAPauseAndStillExpiresItWhenTheServerRuns() {
        WarpFollow follow = new WarpFollow();
        WarpVisuals v = new WarpVisuals(follow);
        follow.hear(41, State.TRANSIT, 41L);
        v.accept(new Warp.Progress(1, State.TRANSIT, Refusal.NONE, DropCause.NONE, "Sol", "Vega", 1000, 300, 50,
                400, true, 0.6f, -0.8f, List.of()), 0);
        long paused = 11 * S;
        assertEquals(1, v.tunnel(paused));
        assertTrue(v.strip(paused));
        assertTrue(v.underWay(paused));
        for (int second = 0; second <= WarpFollow.LEASE_SECONDS; second++) {
            follow.serverSecond();
        }
        assertTrue(follow.lapsed());
        assertEquals(0, v.tunnel(paused + S));
    }

    @Test
    void aGroupThatPrecedesBoardingIsAppliedAfterTheOldTripEnds() {
        WarpFollow follow = new WarpFollow();
        WarpVisuals v = new WarpVisuals(follow);
        var mates = List.of(new Warp.Mate(41, 0, 0), new Warp.Mate(42, 1, 0.35));
        follow.group(new Warp.Group(41, mates), v);
        assertEquals(WarpFollow.Said.BOARDED, follow.hear(41, State.ENGAGING, 41L));
        v.end(0);
        assertTrue(v.accept(at(State.ENGAGING, 0, DropCause.NONE), 0));
        follow.accepted(v);
        assertEquals(mates, v.group());
        follow.group(new Warp.Group(42, List.of(new Warp.Mate(42, 0, 0))), v);
        assertEquals(mates, v.group());
    }

    @Test
    void anotherShipsGroupCannotReplaceThisOneAndAReleaseDropsOnlyTheNamedQueue() {
        WarpFollow follow = new WarpFollow();
        WarpVisuals v = new WarpVisuals(follow);
        var mates = List.of(new Warp.Mate(41, 0, 0), new Warp.Mate(42, 1, 0.35));
        follow.hear(7, State.ENGAGING, 7L);
        follow.group(new Warp.Group(41, mates), v);
        assertTrue(v.group().isEmpty());
        follow.group(new Warp.Group(42, mates), v);
        follow.released(41);
        follow.released(7);
        follow.hear(41, State.TRANSIT, 41L);
        follow.accepted(v);
        assertTrue(v.group().isEmpty());
        follow.hear(42, State.TRANSIT, 42L);
        follow.accepted(v);
        assertEquals(mates, v.group());
        v.end(0);
        follow.group(new Warp.Group(41, mates), v);
        follow.forget();
        follow.hear(41, State.TRANSIT, 41L);
        follow.accepted(v);
        assertTrue(v.group().isEmpty());
    }

    @Test
    void aStallCannotPredictADropOutThatTheServerHasNotReached() {
        WarpFollow follow = new WarpFollow();
        WarpVisuals v = new WarpVisuals(follow);
        follow.hear(41, State.TRANSIT, 41L);
        v.accept(at(State.TRANSIT, 500, DropCause.NONE), 0);
        assertTrue(v.secondsToDropOut(12 * S) >= 9.75);
        assertTrue(Double.isNaN(v.catchClock(12 * S)));
    }

    @Test
    void aTunnelTheServerStopsConfirmingFades() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 100, DropCause.NONE), 0);
        assertEquals(1, v.tunnel(S));
        assertEquals(0, v.tunnel(WarpVisuals.STALE_NANOS + S), "no news: no tunnel");
        assertTrue(!v.strip(WarpVisuals.STALE_NANOS + S));
    }

    @Test
    void aHeldChargeSaysWhyAndWhatToDo() {
        WarpVisuals v = new WarpVisuals();
        v.accept(new Warp.Progress(2, State.CHARGING, Refusal.CORE_OVERHEATED, DropCause.NONE, "Sol", "Vael", 400,
                100, 0, 0, false, 0f, 0f, List.of()), 0);
        assertEquals("WARP FIELD HOLDING  Sol → Vael", v.headline());
        assertEquals("a reactor is overheating: lower its target, flush coolant, or wait", v.detail());
        assertEquals(0.4, v.bar(), 1e-9);
    }

    @Test
    void timeIsMinutesAndSecondsRoundedUp() {
        assertEquals("0:00", WarpVisuals.time(0));
        assertEquals("0:01", WarpVisuals.time(1));
        assertEquals("2:05", WarpVisuals.time(2_500));
    }

    @Test
    void aPassingCheckReadsAsWhatIsInOrderAndAFailingOneAsItsRefusal() {
        assertEquals("route confirmed", WarpVisuals.checkLabel(Warp.Refusal.NO_ROUTE, true));
        assertEquals(Warp.Refusal.NO_ROUTE.text(), WarpVisuals.checkLabel(Warp.Refusal.NO_ROUTE, false));
        assertEquals("Engineering confirmed", WarpVisuals.checkLabel(Warp.Refusal.NOT_CONFIRMED, true));
    }

    @Test
    void turbulenceIsSeenComingThenStrikesThreeTimesFromItsOwnSides() {
        WarpVisuals v = new WarpVisuals();
        assertEquals(TurbulenceMotion.Frame.NONE, v.turbulence(0, false), "nothing before it is told");
        assertEquals(0, v.shudder(0, false));
        long warned = 10 * S;
        v.warned(warned, 77);
        assertEquals(77, v.turbulenceSeed());
        long firstBlow = warned + (long) (TurbulenceMotion.WARNING * S);
        assertSameFrame(TurbulenceMotion.at(0.5, 77, false), v.turbulence(firstBlow + S / 2, false));
        assertSameFrame(TurbulenceMotion.at(0.5, 77, true), v.turbulence(firstBlow + S / 2, true));
        TurbulenceMotion.Blow second = v.blow(1, firstBlow + 2 * S);
        assertEquals(TurbulenceMotion.blow(1, 2.0, 77).side(), second.side(), 1e-12);
        assertEquals(0.25, second.age(), 1e-9);
        assertEquals(TurbulenceMotion.blow(1, 2.0, 77).power(), second.power(), 1e-12);
        assertTrue(v.shudder(warned + S, false) > 0, "the lane shakes while it comes");
        assertTrue(v.shudder(firstBlow + S / 100, false) > v.shudder(firstBlow - S / 100, false), "the blow");
        assertEquals(v.shudder(firstBlow, false) * 0.5, v.shudder(firstBlow, true), 1e-12, "reduced: a tint");
        long over = firstBlow + (long) (TurbulenceMotion.END * S);
        assertEquals(TurbulenceMotion.Frame.NONE, v.turbulence(over, false));
        assertEquals(0, v.shudder(over, false));
        assertTrue(v.blow(0, over).age() > 0, "long struck");
        for (long t = warned - S; t < over + S; t += S / 20) {
            double shudder = v.shudder(t, false);
            assertTrue(shudder >= 0 && shudder <= 1, "0 to 1 at " + t);
        }
    }

    private static void assertSameFrame(TurbulenceMotion.Frame expected, TurbulenceMotion.Frame actual) {
        assertArrayEquals(new double[] {expected.storm(), expected.front(), expected.strain(), expected.flash(),
            expected.clear(), expected.right(), expected.up(), expected.along(), expected.yaw(), expected.pitch(),
            expected.roll()}, new double[] {actual.storm(), actual.front(), actual.strain(), actual.flash(),
                actual.clear(), actual.right(), actual.up(), actual.along(), actual.yaw(), actual.pitch(),
                actual.roll()}, 1e-9);
    }

    @Test
    void withNoTurbulenceItsBlowsAreLongInTheFutureAndFinite() {
        WarpVisuals v = new WarpVisuals();
        TurbulenceMotion.Blow none = v.blow(2, 5 * S);
        assertTrue(Double.isFinite(none.age()) && none.age() < -100, "never struck: " + none);
        assertEquals(0, v.turbulenceSeed());
    }

    @Test
    void theEndOfHerTripForgetsTheTurbulence() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 500, DropCause.NONE), 0);
        v.warned(S, 5);
        v.end(2 * S);
        assertEquals(TurbulenceMotion.Frame.NONE, v.turbulence(4 * S, false));
    }

    @Test
    void herGroupIsToldInItsPlacesAndForgottenWithHerTrip() {
        WarpVisuals v = new WarpVisuals();
        assertEquals(List.of(), v.group(), "alone");
        List<Warp.Mate> mates = List.of(new Warp.Mate(41, 0, 0), new Warp.Mate(42, 1, 0.35));
        v.grouped(new Warp.Group(41, mates));
        assertEquals(mates, v.group());
        v.grouped(new Warp.Group(41, List.of(new Warp.Mate(41, 0, 0))));
        assertEquals(List.of(), v.group(), "a group of one is alone");
        v.grouped(new Warp.Group(41, mates));
        v.accept(at(State.TRANSIT, 500, DropCause.NONE), 0);
        v.end(S);
        assertEquals(List.of(), v.group(), "her trip over, her group is forgotten");
    }
}
