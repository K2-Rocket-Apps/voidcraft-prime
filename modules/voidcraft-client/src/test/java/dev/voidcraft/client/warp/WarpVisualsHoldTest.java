package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The Cosco hang of 2026-12-29: her server's tick stood still for 8 s right after ENGAGE, and the client went on
 * hearing it (Valkyrien Skies' packets, 22 a second). A spin-up the server has not yet ended is held drawn while the
 * server is heard from at all, however long its warp record is in coming; only a server heard from not at all is let
 * go.
 */
class WarpVisualsHoldTest {

    private static final long S = 1_000_000_000L;

    private static Warp.Progress at(State state) {
        return new Warp.Progress(1, state, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 300, 0, 200,
                true, 0.6f, -0.8f, List.of());
    }

    private static Warp.Progress at(State state, Warp.Kind way) {
        return new Warp.Progress(1, state, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", 1000, 300, 0, 200,
                true, 0.6f, -0.8f, List.of(), false, 4, 4, Refusal.NONE, List.of(), 0, way);
    }

    /** Heard from every 50 ms between two moments, as the client stamps it each tick. */
    private static void heardEvery50ms(WarpVisuals v, long from, long to) {
        for (long t = from; t <= to; t += S / 20) {
            v.heard(t);
        }
    }

    @Test
    void aSpinUpOverdueIsHeldDrawnWhileTheServerIsStillHeardFrom() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING), 0);
        heardEvery50ms(v, 0, 15 * S);
        double spinUp = WarpVisuals.spinUpSeconds(Warp.Kind.NORMAL);
        double held = v.snapClock(15 * S);
        assertTrue(held < 0 && held >= -WarpVisuals.HELD_SECONDS, "15 s with no warp record: still drawn, never let go");
        assertEquals(15 - spinUp, v.overdue(15 * S), 1e-9, "how long past its 3 s the spin-up has waited");
        assertTrue(v.strip(15 * S), "her strip stays");
        assertTrue(v.bubble(15 * S).isPresent(), "her warp light stays");
        assertTrue(v.underWay(15 * S));
    }

    @Test
    void newsComingBackAfter15SecondsSnapsHerAsIfItHadComeOnTime() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING), 0);
        heardEvery50ms(v, 0, 15 * S);
        v.accept(at(State.TRANSIT), 15 * S);
        assertEquals(0, v.snapClock(15 * S), 1e-9, "the snap is the moment she is told she has gone");
        assertEquals(0, v.overdue(15 * S), "nothing is overdue once she has gone");
        assertEquals(1, v.flash(15 * S, false), 1e-9);
    }

    @Test
    void aServerHeardFromNotAtAllIsLetGo() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING), 0);
        heardEvery50ms(v, 0, S);
        assertFalse(Double.isNaN(v.snapClock(S + WarpVisuals.STALE_NANOS)), "10 s after the last word: still held");
        long gone = S + WarpVisuals.STALE_NANOS + S / 20;
        assertTrue(Double.isNaN(v.snapClock(gone)), "nothing at all for longer than that: she is let go");
        assertEquals(0, v.overdue(gone), "a spin-up let go is not overdue");
        assertFalse(v.strip(gone));
        assertFalse(v.underWay(gone));
    }

    @Test
    void aServerHeardFromAgainAfterItWasGivenUpTakesHerUpAgainOnlyWithItsRecord() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.ENGAGING), 0);
        long gone = WarpVisuals.STALE_NANOS + S;
        assertTrue(Double.isNaN(v.snapClock(gone)), "unheard of: let go");
        v.heard(gone);
        v.heard(gone + S);
        assertTrue(Double.isNaN(v.snapClock(gone + S)), "heard again, but not of her: nothing pops back");
        assertEquals(0, v.overdue(gone + S));
        v.accept(at(State.TRANSIT), 16 * S);
        assertEquals(0, v.snapClock(16 * S), 1e-9);
        v.accept(at(State.IDLE), 30 * S);
        v.accept(at(State.ENGAGING), 31 * S);
        heardEvery50ms(v, 31 * S, 45 * S);
        assertFalse(Double.isNaN(v.snapClock(45 * S)), "her next spin-up is held as ever");
    }

    @Test
    void onlyASpinUpIsHeldByHearingTheServerOtherPhasesStillNeedTheirRecords() {
        WarpVisuals v = new WarpVisuals();
        v.accept(at(State.TRANSIT), 0);
        heardEvery50ms(v, 0, 15 * S);
        assertEquals(0, v.tunnel(15 * S), "a tunnel the server stops confirming still fades");
    }

    @Test
    void nothingIsOverdueBeforeTheSpinUpIsOverOrOutsideOne() {
        WarpVisuals v = new WarpVisuals();
        assertEquals(0, v.overdue(0), "no trip");
        v.accept(at(State.CHARGING), 0);
        assertEquals(0, v.overdue(S));
        v.accept(at(State.ENGAGING), S);
        assertEquals(0, v.overdue(3 * S), "2 s into a 3 s spin-up");
        assertEquals(0.5, v.overdue(S / 2 + 4 * S), 1e-9);
        v.end(5 * S);
        assertEquals(0, v.overdue(6 * S), "a trip ended is forgotten");
    }

    @Test
    void theRoomSettlesToATrembleWhileSheIsHeldAndKicksAtTheSnapAsEver() {
        for (Warp.Kind way : new Warp.Kind[] {Warp.Kind.NORMAL, Warp.Kind.TRANSWARP, Warp.Kind.RIPTIDE}) {
            WarpVisuals v = new WarpVisuals();
            v.accept(at(State.ENGAGING, way), 0);
            heardEvery50ms(v, 0, 15 * S);
            long due = (long) (WarpVisuals.spinUpSeconds(way) * S);
            double full = v.shake(due, false);
            double before = full;
            for (long t = due; t <= due + 4 * S; t += S / 50) {
                double now = v.shake(t, false);
                assertTrue(now <= before + 1e-9 && before - now < 0.1, way + ": it settles, and without a jump");
                before = now;
            }
            assertTrue(before > 0 && before < 0.2 * full, way + ": a tremble is left, was " + full + " is " + before);
            WarpVisuals onTime = new WarpVisuals();
            onTime.accept(at(State.ENGAGING, way), 0);
            onTime.accept(at(State.TRANSIT, way), due);
            v.accept(at(State.TRANSIT, way), 12 * S);
            assertEquals(onTime.shake(due + S / 10, false), v.shake(12 * S + S / 10, false), 1e-6, way + ": her snap");
        }
    }
}
