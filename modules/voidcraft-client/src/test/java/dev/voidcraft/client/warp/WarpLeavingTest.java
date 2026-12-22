package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0171 Amendment 7: what a client still shows of a ship's warp once its player is no longer aboard her, or is
 * aboard another. Nothing, from the record that says so on; and nothing after {@link WarpVisuals#STALE_NANOS} if the
 * record never comes.
 */
class WarpLeavingTest {

    private static final long S = 1_000_000_000L;

    private static Warp.Progress at(long request, State state, Refusal refusal) {
        return new Warp.Progress(request, state, refusal, DropCause.NONE, "Sol", "Vael", 500, 300, 0, 200, true,
                0.6f, -0.8f, List.of());
    }

    private static CrewReport on(long ship, long request, State state) {
        return CrewReport.aboard(ship, at(request, state, Refusal.NONE));
    }

    /** Every amount the screen, the sky and the HUD draw for someone inside a warping ship. */
    private static void showsNothing(WarpVisuals v, long now, String when) {
        assertEquals(0, v.stretch(now, false), when + ": the stars are not stretched");
        assertEquals(0, v.tunnel(now), when + ": no tunnel");
        assertEquals(0, v.flash(now, false), when + ": no flash");
        assertEquals(0, v.shudder(now, false), when + ": no shudder");
        assertEquals(0, v.exitShock(now), when + ": no shock");
        assertFalse(v.strip(now), when + ": no strip");
        assertFalse(v.emergency(), when);
        assertEquals(State.IDLE, v.current().state(), when);
    }

    /** The owner's report, on the client: off the ship in the spin-up, and the animation played on. */
    @Test
    void leavingDuringTheSpinUpEndsEveryInsideEffectAtOnce() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.CHARGING), 0);
        v.accept(on(70, 3, State.READY), S);
        v.accept(on(70, 3, State.ENGAGING), 2 * S);
        assertTrue(v.stretch(3 * S, false) > 0.3);
        assertTrue(v.strip(3 * S));
        v.accept(CrewReport.left(70), 3 * S);
        showsNothing(v, 3 * S, "the moment they left");
        showsNothing(v, 5 * S, "and when she jumps without them");
    }

    @Test
    void leavingWhileSheChargesOrStandsReadyTakesTheStripAway() {
        for (State state : List.of(State.CHARGING, State.READY, State.COOLDOWN)) {
            WarpVisuals v = new WarpVisuals();
            v.accept(on(70, 3, state), 0);
            assertTrue(v.strip(S));
            v.accept(CrewReport.left(70), S);
            showsNothing(v, S, state.name());
        }
    }

    /** Not a drop-out: the tunnel of a ship they are no longer in does not collapse round them. */
    @Test
    void fallingOutInTransitEndsTheTunnelWithoutACollapseOrAFlash() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.ENGAGING), 0);
        v.accept(on(70, 3, State.TRANSIT), 3 * S);
        v.shudder(5 * S - 1);
        assertTrue(v.tunnel(5 * S) > 0 && v.shudder(5 * S, false) > 0);
        v.accept(CrewReport.left(70), 5 * S);
        showsNothing(v, 5 * S, "the moment they fell");
        showsNothing(v, 5 * S + WarpVisuals.COLLAPSE_NANOS / 2, "after");
    }

    /** Request numbers are counted per ship: another ship's lower one is not an old record of this one's. */
    @Test
    void anotherShipsRecordReplacesThisOnesWhateverItsRequestNumber() {
        for (long request : new long[] {1, 5, 9}) {
            WarpVisuals v = new WarpVisuals();
            v.accept(on(70, 5, State.ENGAGING), 0);
            v.accept(on(80, request, State.CHARGING), 2 * S);
            assertEquals(State.CHARGING, v.current().state(), "request " + request);
            assertEquals(0, v.stretch(2 * S, false), "request " + request);
            assertTrue(v.strip(2 * S));
        }
    }

    /** Two ships in the same state with the same number: the second one's spin-up starts from its own beginning. */
    @Test
    void anotherShipsSpinUpStartsAfresh() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.ENGAGING), 0);
        v.accept(on(80, 1, State.ENGAGING), 2 * S);
        assertEquals(0, v.stretch(2 * S, false), 1e-9);
        assertEquals(0.5, v.stretch(2 * S + WarpVisuals.SPIN_UP_NANOS / 2, false), 1e-9);
    }

    /** From a tunnel straight onto a ship that is charging: her record is not the old ship's drop-out. */
    @Test
    void boardingAnotherShipOutOfATunnelIsNotADropOut() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.TRANSIT), 0);
        v.accept(on(80, 1, State.CHARGING), 2 * S);
        assertEquals(0, v.tunnel(2 * S));
        assertEquals(0, v.exitShock(2 * S));
        assertEquals(0, v.flash(2 * S, false));
    }

    @Test
    void aLeavingRecordAboutAShipTheyAreNoLongerToldOfChangesNothing() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.ENGAGING), 0);
        v.accept(on(80, 1, State.ENGAGING), S);
        v.accept(CrewReport.left(70), 2 * S);
        assertEquals(State.ENGAGING, v.current().state());
        assertTrue(v.stretch(2 * S, false) > 0.3, "she is still spinning up round them");
    }

    @Test
    void boardingAgainShowsHerAgain() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 4, State.ENGAGING), 0);
        v.accept(CrewReport.left(70), S);
        v.accept(on(70, 4, State.ENGAGING), 2 * S);
        assertEquals(State.ENGAGING, v.current().state());
        assertTrue(v.strip(2 * S));
    }

    /** A drive that stood down before they came aboard is not news to them. */
    @Test
    void boardingAShipWhoseDriveStoodDownLongAgoShowsNoStrip() {
        WarpVisuals v = new WarpVisuals();
        v.accept(CrewReport.aboard(70, at(4, State.IDLE, Refusal.CORE_OFFLINE)), 0);
        assertFalse(v.strip(S));
        v.accept(on(70, 5, State.CHARGING), 2 * S);
        v.accept(CrewReport.aboard(70, at(5, State.IDLE, Refusal.CORE_OFFLINE)), 3 * S);
        assertTrue(v.strip(4 * S), "one that stands down round them is");
    }

    /** The record that ends it never arrives: the server stopped, or the message was not sent. */
    @Test
    void withNoMoreRecordsEverythingEndsInTenSeconds() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.ENGAGING), 0);
        assertTrue(v.stretch(S, false) > 0);
        assertEquals(0, v.stretch(10 * S + 1, false));
        assertFalse(v.strip(10 * S + 1));
        v.accept(on(70, 3, State.TRANSIT), 11 * S);
        assertTrue(v.hum(12 * S));
        assertEquals(0, v.tunnel(21 * S + 1));
        assertFalse(v.hum(21 * S + 1), "her hum ends with her tunnel");
    }

    /**
     * Single ticks on record round a warp, in milliseconds: 4,674 with the owner aboard
     * (verification/2026-11-23-lan-playtest/latest.log, right after WARP-DEPART), 4,745 and 2,876 in
     * verification/warp-crew's own second run. No record is sent in one, and nobody has left her.
     */
    @Test
    void noStallOnRecordTakesAnythingFromHerCrew() {
        for (long stall : new long[] {2_070, 2_876, 4_674, 4_745}) {
            // A stall may begin just as a renewal falls due.
            long silence = (stall + CrewReport.RENEW_TICKS * 50L) * S / 1000;
            WarpVisuals v = new WarpVisuals();
            v.accept(on(70, 3, State.ENGAGING), 0);
            assertTrue(v.strip(silence), "the strip, through " + stall + " ms");
            assertTrue(v.stretch(silence, false) > 0.7, "the spin-up, through " + stall + " ms");
            v.accept(on(70, 3, State.TRANSIT), silence);
            long open = silence + WarpVisuals.OPEN_NANOS;
            for (long t = open; t <= silence + silence; t += S / 100) {
                assertEquals(1, v.tunnel(t), "the tunnel, through " + stall + " ms");
                assertTrue(v.hum(t), "the hum, through " + stall + " ms");
            }
        }
    }

    @Test
    void aServerSilentForLongerIsPickedUpWhereItWas() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.TRANSIT), 0);
        assertEquals(0, v.tunnel(11 * S));
        v.accept(on(70, 3, State.TRANSIT), 12 * S);
        assertEquals(1, v.tunnel(12 * S), "open, not opening again");
        assertTrue(v.hum(12 * S), "and heard again");
        assertEquals(0, v.flash(12 * S, false), "and no second flash");
    }

    /** The tunnel is long gone from the screen: it does not jump back to collapse. */
    @Test
    void aTunnelThatEndedInSilenceDoesNotComeBackToCollapse() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.TRANSIT), 0);
        v.accept(on(70, 3, State.ARRIVING), 11 * S);
        assertEquals(0, v.tunnel(11 * S));
        assertEquals(0, v.exitShock(11 * S));
        assertEquals(0, v.flash(11 * S, false));
        assertTrue(v.strip(11 * S), "what she is doing now is still said");
        WarpVisuals heard = new WarpVisuals();
        heard.accept(on(70, 3, State.TRANSIT), 0);
        heard.accept(on(70, 3, State.ARRIVING), 5 * S);
        assertEquals(1, heard.tunnel(5 * S), "one still on the screen does");
    }

    /** Singleplayer: Escape stops the server, so nothing arrives until the menu is closed. */
    @Test
    void aMinuteInThePauseMenuEndsNothing() {
        WarpVisuals v = new WarpVisuals();
        WarpClock clock = new WarpClock();
        v.accept(on(70, 3, State.TRANSIT), clock.read(0, false));
        clock.read(4 * S, true);
        assertEquals(1, v.tunnel(clock.read(30 * S, true)), "behind the menu");
        long back = clock.read(64 * S, false);
        assertEquals(1, v.tunnel(back), "the first frame after it closes, before the server's next record");
        assertTrue(v.strip(back) && v.hum(back));
        assertEquals(0, v.tunnel(clock.read(71 * S, false)), "and a silent server still ends it");
    }

    /** The server says QUARANTINED once and does not renew it, so the client's limit is all there is to read it by. */
    @Test
    void theStripThatSaysTheDriveIsHeldStaysLongEnoughToRead() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.QUARANTINED), 0);
        assertTrue(v.strip(8 * S));
        assertFalse(v.strip(11 * S));
    }

    /**
     * On a slow connection a player can be read off her for a tick and back. The record ends and begins again; her drive
     * did not start again, so its sound does not either.
     */
    @Test
    void comingStraightBackDoesNotSoundTheSameStepAgain() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.CHARGING), 0);
        v.accept(CrewReport.left(70), 5 * S);
        long back = 5 * S + S / 10;
        assertEquals(Optional.empty(), WarpCues.on(v.heard(back), on(70, 3, State.CHARGING)));
        assertEquals(Optional.of(CombatCue.WARP_READY), WarpCues.on(v.heard(back), on(70, 3, State.READY)),
                "a step she took meanwhile is news");
        assertEquals(Optional.of(CombatCue.WARP_ARM), WarpCues.on(v.heard(back), on(70, 4, State.CHARGING)),
                "and so is another warp");
        assertEquals(Optional.of(CombatCue.WARP_ARM), WarpCues.on(v.heard(back), on(80, 3, State.CHARGING)),
                "and another ship's");
        assertEquals(Optional.of(CombatCue.WARP_ARM), WarpCues.on(v.heard(7 * S), on(70, 3, State.CHARGING)),
                "someone who was away is told what she is doing");
        v.invalidate();
        assertEquals(Optional.of(CombatCue.WARP_ARM), WarpCues.on(v.heard(back), on(70, 3, State.CHARGING)),
                "nothing is kept over a disconnect");
    }

    /** develop sounded the abort for a spin-up that ended: the ship they left has not aborted. */
    @Test
    void leavingSoundsNothingAndBoardingAnotherSoundsHerOwnStep() {
        assertEquals(Optional.empty(), WarpCues.on(on(70, 1, State.ENGAGING), CrewReport.left(70)));
        assertEquals(Optional.empty(), WarpCues.on(CrewReport.aboard(70, at(1, State.CHARGING, Refusal.CORE_OFFLINE)),
                CrewReport.left(70)));
        assertEquals(Optional.of(CombatCue.WARP_ENGAGE), WarpCues.on(on(70, 1, State.ENGAGING),
                on(80, 1, State.ENGAGING)));
        assertEquals(Optional.empty(), WarpCues.on(on(70, 1, State.ENGAGING),
                CrewReport.aboard(80, at(1, State.IDLE, Refusal.NONE))), "her idle drive is not the other's abort");
        assertEquals(Optional.of(CombatCue.WARP_READY), WarpCues.on(on(70, 1, State.CHARGING),
                on(70, 1, State.READY)), "the same ship: as before");
    }

    /** What stops when a player leaves is everything the crew can have been played: nothing rings on without them. */
    @Test
    void everyCueTheCrewCanHearIsOneThatStopsWhenTheyLeave() {
        for (State was : State.values()) {
            for (State now : State.values()) {
                for (DropCause cause : DropCause.values()) {
                    Warp.Progress after = new Warp.Progress(2, now, Refusal.CORE_OFFLINE, cause, "", "", 0, 0, 0, 0,
                            false, 0f, 0f, List.of());
                    WarpCues.on(at(1, was, Refusal.NONE), after).ifPresent(cue ->
                            assertTrue(WarpCues.CREW_ONE_SHOTS.contains(cue), cue + " after " + was + " to " + now));
                }
            }
        }
    }

    /** The server's renewal and the client's limit are one decision: forty renewals, ten seconds. */
    @Test
    void theLimitIsFortyOfTheServersRenewals() {
        assertEquals(10 * S, WarpVisuals.STALE_NANOS);
        assertEquals(40, WarpVisuals.STALE_NANOS / (CrewReport.RENEW_TICKS * 50_000_000L));
    }
}
