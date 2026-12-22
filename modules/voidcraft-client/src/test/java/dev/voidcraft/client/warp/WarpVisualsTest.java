package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D9: every warp visual amount follows the server's records and the clock, and nothing else. */
class WarpVisualsTest {

    private static final long S = 1_000_000_000L;

    private static Warp.Progress at(State state, int permille, DropCause cause) {
        return new Warp.Progress(1, state, Refusal.NONE, cause, "Sol", "Alpha Centauri", 1000, 300, permille, 200,
                true, 0.6f, -0.8f, List.of());
    }

    private static WarpConductor.Frame seen(WarpVisuals v, long now, boolean reducedMotion, boolean reducedFlash) {
        return new WarpConductor().frame(v, now,
                new AccessibilityConfig(reducedMotion, reducedFlash, false, 1, false, true));
    }

    @Test
    void spinUpShutsOutTheStarsThenTheShotFlashesAndSheIsInTheBore() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING, 0, DropCause.NONE), 0);
        assertEquals(1, seen(v, S * 3 / 2, false, false).blackout, 1e-6);
        assertTrue(seen(v, S * 5 / 2, false, false).viewKick != 0);
        assertEquals(0, seen(v, S * 5 / 2, true, false).viewKick, "reduced motion: the view does not close in");
        assertEquals(0, seen(v, S, false, false).deep);
        v.accept(at(State.TRANSIT, 0, DropCause.NONE), 3 * S);
        assertTrue(seen(v, 3 * S + S / 100, false, false).flash > 1);
        assertEquals(0, seen(v, 3 * S + S / 100, false, true).flash, "reduced flash: none");
        assertEquals(1, seen(v, 3 * S + S / 10, false, false).deep, 1e-6);
        assertEquals("WARP  Sol → Alpha Centauri", v.headline());
        assertTrue(v.detail().contains("arrival in 0:10"));
    }

    @Test
    void dropOutBreaksTheBoreForAnEmergency() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 400, DropCause.NONE), 0);
        v.accept(at(State.DROPPING_OUT, 400, DropCause.POWER_LOST), 5 * S);
        assertEquals(WarpVisuals.Stage.EXIT, v.stage(5 * S));
        assertTrue(seen(v, 5 * S + S * 2 / 5, false, false).distress > 1, "its walls break up");
        assertTrue(seen(v, 5 * S + S * 2 / 5, false, false).alpha > 0.4);
        assertEquals(WarpVisuals.Stage.NONE, v.stage(5 * S + WarpVisuals.EXIT_NANOS));
        assertEquals("EMERGENCY DROP OUT", v.headline());
        assertTrue(v.detail().contains("the coils lost power"));
    }

    @Test
    void theWayOutBeginsWithTheRecordThatEndsTheTransitAndRunsOut() {
        WarpVisuals v = new WarpVisuals();
        assertEquals(WarpVisuals.Stage.NONE, v.stage(0), "nothing before a warp");
        v.accept(at(State.TRANSIT, 900, DropCause.NONE), 0);
        assertEquals(WarpVisuals.Stage.TRANSIT, v.stage(S), "no way out while she is in it");
        v.accept(at(State.ARRIVING, 1000, DropCause.NONE), 2 * S);
        assertEquals(1, seen(v, 2 * S, false, false).alpha, 1e-6);
        assertEquals(0.5, seen(v, 2 * S + S * 6 / 5, false, false).alpha, 1e-6);
        assertEquals(0, seen(v, 2 * S + S * 3 / 2, false, false).alpha, 1e-6);
        assertEquals(WarpVisuals.Stage.EXIT, v.stage(2 * S + 1));
        v.invalidate();
        assertEquals(WarpVisuals.Stage.NONE, v.stage(2 * S + 1), "forgotten on a disconnect");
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
    void anArrivalBreaksNothing() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 900, DropCause.NONE), 0);
        v.accept(at(State.ARRIVING, 1000, DropCause.NONE), S);
        assertEquals(0, seen(v, S + S * 2 / 5, false, false).distress);
    }

    @Test
    void aTunnelTheServerStopsConfirmingFades() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT, 100, DropCause.NONE), 0);
        assertEquals(1, seen(v, S, false, false).alpha, 1e-6);
        assertTrue(!seen(v, WarpVisuals.STALE_NANOS + S, false, false).shown, "no news: no bore");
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
}
