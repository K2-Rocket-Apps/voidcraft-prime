package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        v.invalidate();
        assertEquals(0, v.exitShock(2 * S + 1), "forgotten on a disconnect");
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
}
