package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpVisuals.Stage;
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

    /** What someone inside sees at a moment: the one thing the sky, the rooms and the view are drawn from. */
    private static WarpConductor.Frame seen(WarpVisuals v, long now) {
        return new WarpConductor().frame(v, now, AccessibilityConfig.defaults());
    }

    /** Everything the sky, the rooms, the view and the HUD show someone inside a warping ship. */
    private static void showsNothing(WarpVisuals v, long now, String when) {
        assertEquals(Stage.NONE, v.stage(now), when);
        WarpConductor.Frame seen = seen(v, now);
        assertFalse(seen.shown, when + ": no bore");
        assertEquals(0, seen.alpha, when + ": nothing over the stars");
        assertEquals(0, seen.flash, when + ": no flash");
        assertEquals(0, seen.room, when + ": no light in her rooms");
        assertEquals(0, WarpRoomLight.hold(seen), when + ": her own lights are back");
        assertEquals(0, Math.abs(seen.shake[0]) + Math.abs(seen.shake[1]) + Math.abs(seen.shake[2]),
                when + ": no shake");
        assertEquals(0, seen.viewKick, when + ": no kick");
        assertFalse(v.strip(now), when + ": no strip");
        assertFalse(v.emergency(), when);
        assertEquals(State.IDLE, v.current().state(), when);
    }

    /** She is in transit and the bore is all there is to see: no share of the stars shows through it. */
    private static void inTheBore(WarpVisuals v, long now, String when) {
        assertEquals(Stage.TRANSIT, v.stage(now), when);
        WarpConductor.Frame seen = seen(v, now);
        assertTrue(seen.shown, when);
        assertEquals(1, seen.alpha, 1e-6, when);
        assertEquals(1, seen.deep, 1e-6, when);
    }

    /** The owner's report, on the client: off the ship in the spin-up, and the animation played on. */
    @Test
    void leavingDuringTheSpinUpEndsEveryInsideEffectAtOnce() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.CHARGING), 0);
        v.accept(on(70, 3, State.READY), S);
        v.accept(on(70, 3, State.ENGAGING), 2 * S);
        assertEquals(Stage.SPIN, v.stage(3 * S - 1));
        assertTrue(seen(v, 3 * S - 1).alpha > 0.3 && WarpRoomLight.hold(seen(v, 3 * S - 1)) > 0.3);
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
        v.shudder(5 * S - S / 2);
        inTheBore(v, 5 * S, "aboard");
        assertTrue(Math.abs(seen(v, 5 * S).shake[0]) > 0, "and it shudders");
        v.accept(CrewReport.left(70), 5 * S);
        showsNothing(v, 5 * S, "the moment they fell");
        showsNothing(v, 5 * S + WarpVisuals.EXIT_NANOS / 4, "after");
    }

    /** Request numbers are counted per ship: another ship's lower one is not an old record of this one's. */
    @Test
    void anotherShipsRecordReplacesThisOnesWhateverItsRequestNumber() {
        for (long request : new long[] {1, 5, 9}) {
            WarpVisuals v = new WarpVisuals();
            v.accept(on(70, 5, State.ENGAGING), 0);
            v.accept(on(80, request, State.CHARGING), 2 * S);
            assertEquals(State.CHARGING, v.current().state(), "request " + request);
            assertEquals(Stage.CHARGE, seen(v, 2 * S + 1).stage, "request " + request);
            assertTrue(v.strip(2 * S));
        }
    }

    /** Two ships in the same state with the same number: the second one's spin-up starts from its own beginning. */
    @Test
    void anotherShipsSpinUpStartsAfresh() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.ENGAGING), 0);
        v.accept(on(80, 1, State.ENGAGING), 2 * S);
        WarpVisuals other = new WarpVisuals();
        other.accept(on(80, 1, State.ENGAGING), 2 * S);
        for (long into : new long[] {0, WarpVisuals.SPIN_UP_NANOS / 2, WarpVisuals.SPIN_UP_NANOS - 1}) {
            assertEquals(Stage.SPIN, v.stage(2 * S + into));
            assertEquals(seen(other, 2 * S + into).blackout, seen(v, 2 * S + into).blackout, 1e-6);
        }
        assertEquals(0, seen(v, 2 * S).blackout, "the dark comes late in a spin-up: this one has only begun");
        assertEquals(1, seen(v, 2 * S + WarpVisuals.SPIN_UP_NANOS / 2).blackout, 1e-6);
    }

    /** From a tunnel straight onto a ship that is charging: her record is not the old ship's drop-out. */
    @Test
    void boardingAnotherShipOutOfATunnelIsNotADropOut() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.TRANSIT), 0);
        v.accept(on(80, 1, State.CHARGING), 2 * S);
        for (long now = 2 * S; now < 2 * S + WarpVisuals.EXIT_NANOS; now += S / 20) {
            assertEquals(Stage.CHARGE, v.stage(now), "no way out of the other's bore");
            assertEquals(0, seen(v, now).deep, "nor the bore itself");
            assertEquals(0, seen(v, now).flash);
        }
    }

    @Test
    void aLeavingRecordAboutAShipTheyAreNoLongerToldOfChangesNothing() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 1, State.ENGAGING), 0);
        v.accept(on(80, 1, State.ENGAGING), S);
        v.accept(CrewReport.left(70), 2 * S);
        assertEquals(State.ENGAGING, v.current().state());
        assertEquals(Stage.SPIN, v.stage(2 * S), "she is still spinning up round them");
        assertTrue(seen(v, 2 * S).alpha > 0.3);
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
        assertEquals(Stage.SPIN, seen(v, S).stage);
        assertFalse(seen(v, 10 * S + 1).shown);
        assertFalse(v.strip(10 * S + 1));
        v.accept(on(70, 3, State.TRANSIT), 11 * S);
        assertTrue(v.hum(12 * S));
        inTheBore(v, 12 * S, "while she still says so");
        assertFalse(seen(v, 21 * S + 1).shown);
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
            assertEquals(Stage.SPIN, v.stage(silence), "the spin-up, through " + stall + " ms");
            assertEquals(1, seen(v, silence).alpha, 1e-6, "all of it, through " + stall + " ms");
            v.accept(on(70, 3, State.TRANSIT), silence);
            for (long t = silence; t <= silence + silence; t += S / 100) {
                inTheBore(v, t, "the bore, through " + stall + " ms");
                assertTrue(v.hum(t), "the hum, through " + stall + " ms");
            }
        }
    }

    @Test
    void aServerSilentForLongerIsPickedUpWhereItWas() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.TRANSIT), 0);
        assertFalse(seen(v, 11 * S).shown);
        v.accept(on(70, 3, State.TRANSIT), 12 * S);
        assertEquals(Stage.TRANSIT, v.stage(12 * S), "in it, not fired into it again");
        assertTrue(v.hum(12 * S), "and heard again");
        assertEquals(0, seen(v, 12 * S + 1).flash, "and no second flash");
        inTheBore(v, 13 * S, "back before a second is out");
    }

    /** The tunnel is long gone from the screen: it does not jump back to run out of its bore. */
    @Test
    void aTunnelThatEndedInSilenceDoesNotComeBackToCollapse() {
        WarpVisuals v = new WarpVisuals();
        v.accept(on(70, 3, State.TRANSIT), 0);
        v.accept(on(70, 3, State.ARRIVING), 11 * S);
        assertEquals(Stage.NONE, v.stage(11 * S));
        assertFalse(seen(v, 11 * S).shown);
        assertTrue(v.strip(11 * S), "what she is doing now is still said");
        WarpVisuals heard = new WarpVisuals();
        heard.accept(on(70, 3, State.TRANSIT), 0);
        heard.accept(on(70, 3, State.ARRIVING), 5 * S);
        assertEquals(Stage.EXIT, heard.stage(5 * S), "one still on the screen does");
        assertEquals(1, seen(heard, 5 * S).alpha, 1e-6);
    }

    /** Singleplayer: Escape stops the server, so nothing arrives until the menu is closed. */
    @Test
    void aMinuteInThePauseMenuEndsNothing() {
        WarpVisuals v = new WarpVisuals();
        WarpClock clock = new WarpClock();
        v.accept(on(70, 3, State.TRANSIT), clock.read(0, false));
        clock.read(4 * S, true);
        inTheBore(v, clock.read(30 * S, true), "behind the menu");
        long back = clock.read(64 * S, false);
        inTheBore(v, back, "the first frame after it closes, before the server's next record");
        assertTrue(v.strip(back) && v.hum(back));
        assertFalse(seen(v, clock.read(71 * S, false)).shown, "and a silent server still ends it");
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
     * On a slow connection a player can be read off her for a tick and back. The record ends and begins again; her
     * drive did not start again, so its sound does not either.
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
