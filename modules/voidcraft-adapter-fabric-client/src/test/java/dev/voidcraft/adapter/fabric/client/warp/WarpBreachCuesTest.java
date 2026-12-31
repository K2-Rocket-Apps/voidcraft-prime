package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.BreachRole;
import dev.voidcraft.model.warp.Warp.BreachStage;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 C7: what a crew's client holds of a break-in, from the server's cues alone. The film counts seconds q from
 * the tear; the notice tells it ahead, and the tear itself puts q at zero when the move is really made. The shake is a
 * strength for a length, nothing more.
 */
class WarpBreachCuesTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long T0 = 7 * SECOND;

    private static Warp.Breach notice(long guest, int tearIn) {
        return new Warp.Breach(BreachStage.BREAKING_IN, BreachRole.CHASER, 41, guest, 0, tearIn,
                Warp.Breach.STRAIN_PERMILLE, tearIn);
    }

    @Test
    void theNoticeCountsTheFilmFromTheTearAhead() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        WarpBreachCues.View view = cues.views(T0).get(0);
        assertEquals(-5.0, view.q(), 1e-9, "five seconds before the tear");
        assertEquals(BreachStage.BREAKING_IN, view.stage());
        assertEquals(41, view.host());
        assertEquals(9, view.guest());
        assertEquals(0.0, cues.views(T0 + 5 * SECOND).get(0).q(), 1e-9);
    }

    @Test
    void theTearPutsTheFilmAtZeroWhenTheMoveIsReallyMade() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        long late = T0 + 5 * SECOND + SECOND / 4;
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), late);
        WarpBreachCues.View view = cues.views(late).get(0);
        assertEquals(0.0, view.q(), 1e-9, "a quarter second late, and the film waits for it");
        assertEquals(BreachStage.TEAR, view.stage());
    }

    @Test
    void aTearHeldForItsGroundIsWaitedForAsLongAsItTakesAndThenTears() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        long due = T0 + 5 * SECOND;
        cues.told(new Warp.Breach(BreachStage.HELD, BreachRole.CHASER, 41, 9, 0, 0, 0, 0), due);
        long late = due + 170 * SECOND;
        WarpBreachCues.View view = cues.views(late).get(0);
        assertEquals(BreachStage.BREAKING_IN, view.stage(), "she is at the wall and not through it");
        assertTrue(view.q() > 0, "past the tick it was due, where the film stands still before the tear");
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), late);
        assertEquals(0.0, cues.views(late).get(0).q(), 1e-9);
        assertEquals(List.of(), cues.views(late + 6 * SECOND), "and it ends as any other");
    }

    @Test
    void aTearHeldThatComesToNothingIsGoneAtOnce() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        cues.told(new Warp.Breach(BreachStage.HELD, BreachRole.CHASER, 41, 9, 0, 0, 0, 0), T0 + 5 * SECOND);
        cues.told(new Warp.Breach(BreachStage.FAILED, BreachRole.CHASER, 41, 9, 0, 0, 0, 0), T0 + 60 * SECOND);
        assertEquals(List.of(), cues.views(T0 + 60 * SECOND));
    }

    @Test
    void aClientThatOnlyHeardItIsHeldShowsHerAtTheWallAndATornOneIsNotPutBack() {
        WarpBreachCues cues = new WarpBreachCues();
        Warp.Breach waits = new Warp.Breach(BreachStage.HELD, BreachRole.HOST, 41, 9, 1, 0, 0, 0);
        cues.told(waits, T0);
        assertEquals(BreachStage.BREAKING_IN, cues.views(T0 + 40 * SECOND).get(0).stage());
        assertEquals(1, cues.views(T0 + 40 * SECOND).get(0).side());
        cues.told(Warp.Breach.tear(BreachRole.HOST, 41, 9, 1), T0 + 41 * SECOND);
        cues.told(waits, T0 + 41 * SECOND + 1);
        assertEquals(BreachStage.TEAR, cues.views(T0 + 42 * SECOND).get(0).stage());
        assertEquals(List.of(), cues.views(T0 + 48 * SECOND));
    }

    @Test
    void theHostStaysWarnedWhileTheTearIsHeld() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 100, 0, 0), T0);
        cues.told(new Warp.Breach(BreachStage.HELD, BreachRole.HOST, 41, 9, 0, 0, 0, 0), T0 + 5 * SECOND);
        WarpBreachAlert alert = cues.alert(T0 + 30 * SECOND).orElseThrow();
        assertEquals(WarpBreachAlert.Kind.CLOSING, alert.kind());
        assertEquals(0, alert.contactTicks());
    }

    /**
     * Picture review F4: the ending of a held tear is told to her crew by ship, so a player who left that crew in the
     * hold never hears it. What this client holds of a trip's break-ins ends with this crew's trip.
     */
    @Test
    void aHeldTearEndsWhenThisCrewsTripDoesAndIsNotCarriedIntoTheNext() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.crew(Warp.State.TRANSIT);
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 100, 0, 0), T0);
        cues.told(new Warp.Breach(BreachStage.HELD, BreachRole.HOST, 41, 9, 0, 0, 0, 0), T0 + 5 * SECOND);
        cues.crew(Warp.State.TRANSIT);
        assertEquals(1, cues.views(T0 + 20 * SECOND).size(), "held while the trip goes on");
        cues.crew(Warp.State.IDLE); // died and respawned elsewhere, stepped or beamed off: her record is not theirs
        assertEquals(List.of(), cues.views(T0 + 21 * SECOND));
        assertTrue(cues.alert(T0 + 21 * SECOND).isEmpty(), "and no warning of her stands");
        cues.crew(Warp.State.CHARGING);
        cues.crew(Warp.State.TRANSIT); // the next trip aboard the same host
        assertEquals(List.of(), cues.views(T0 + 90 * SECOND), "no film of the old chaser at her wall");
        assertTrue(cues.alert(T0 + 90 * SECOND).isEmpty());
    }

    /** The server may tell her crew a ship is closing a tick before her record there says TRANSIT: it is kept. */
    @Test
    void aCueToldBeforeTheRecordSaysTransitIsKept() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.crew(Warp.State.ENGAGING);
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 340, 0, 0), T0);
        cues.crew(Warp.State.ENGAGING);
        cues.crew(Warp.State.TRANSIT);
        cues.crew(Warp.State.TRANSIT);
        assertEquals(1, cues.views(T0 + SECOND).size());
        assertEquals(WarpBreachAlert.Kind.CLOSING, cues.alert(T0 + SECOND).orElseThrow().kind());
    }

    /** She got away as the trip ended: that is pictured its 6 s as before, and then let go by its own clock. */
    @Test
    void sheGotAwayIsStillHeldItsSixSecondsPastTheEndOfTheTrip() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.crew(Warp.State.TRANSIT);
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.CHASER, 41, 9, 0, 340, 0, 0), T0);
        long told = T0 + 5 * SECOND;
        cues.told(new Warp.Breach(BreachStage.GOT_AWAY, BreachRole.CHASER, 41, 9, 0, 0, 0, 0), told);
        cues.crew(Warp.State.DROPPING_OUT);
        assertTrue(cues.views(told + 3 * SECOND).get(0).away());
        assertEquals(List.of(), cues.views(told + 6 * SECOND + 1));
    }

    /**
     * A second net under the trip's end: the server stands a ship down after 3 minutes waiting for her ground, so a
     * held tear nothing more is heard of is let go here at twice that, warning and all.
     */
    @Test
    void aHeldTearNeverToldAgainIsLetGoLongAfterTheServerWouldHaveStoodHerDown() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 100, 0, 0), T0);
        long due = T0 + 5 * SECOND;
        cues.told(new Warp.Breach(BreachStage.HELD, BreachRole.HOST, 41, 9, 0, 0, 0, 0), due);
        assertTrue(WarpBreachCues.HELD_TEAR_TICKS >= 2 * 3_600, "past the server's stand-down, with room to spare");
        long last = due + WarpBreachCues.HELD_TEAR_TICKS * WarpBreachCues.TICK_NANOS;
        assertTrue(cues.alert(due + 180 * SECOND + SECOND).isPresent(), "past the stand-down she is still awaited");
        assertTrue(cues.alert(last).isPresent());
        assertEquals(1, cues.views(last).size());
        assertTrue(cues.alert(last + 1).isEmpty(), "the warning ends with it, though nothing asked for the views");
        assertEquals(List.of(), cues.views(last + 1));
    }

    @Test
    void theShakeIsTheStrainUntilTheTearThenOneHardKnockForItsLength() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        assertEquals(0.45, cues.views(T0 + SECOND).get(0).shake(), 1e-9);
        long tear = T0 + 5 * SECOND;
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), tear);
        assertEquals(1.0, cues.views(tear + SECOND).get(0).shake(), 1e-9);
        assertEquals(0.0, cues.views(tear + 4_500_000_000L).get(0).shake(), 1e-9, "its length is 4.4 s");
    }

    @Test
    void aBreakInIsHeldFiveSecondsPastTheTearAndAFailedOneAtOnceIsGone() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), T0 + 5 * SECOND);
        cues.told(new Warp.Breach(BreachStage.JOINED, BreachRole.CHASER, 41, 9, 0, 0, 0, 0), T0 + 5 * SECOND + 1);
        assertEquals(BreachStage.JOINED, cues.views(T0 + 6 * SECOND).get(0).stage());
        assertEquals(1, cues.views(T0 + 10 * SECOND).size());
        assertEquals(List.of(), cues.views(T0 + 10 * SECOND + 1));
        cues.told(notice(12, 100), T0);
        cues.told(new Warp.Breach(BreachStage.FAILED, BreachRole.CHASER, 41, 12, 0, 0, 0, 0), T0 + SECOND);
        assertEquals(List.of(), cues.views(T0 + SECOND));
    }

    @Test
    void twoChasersAtOneTearAreTwoBreaksIn() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        cues.told(notice(12, 100), T0);
        assertEquals(2, cues.views(T0).size());
        cues.clear();
        assertEquals(List.of(), cues.views(T0), "a disconnect forgets them");
    }

    @Test
    void aClosingShipIsShownUntilSheIsDue() {
        WarpBreachCues cues = new WarpBreachCues();
        Warp.Breach closing = new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 600, 0, 0);
        cues.told(closing, T0);
        assertEquals(Optional.of(closing), cues.closing(T0 + 29 * SECOND));
        assertTrue(cues.closing(T0 + 30 * SECOND + 1).isEmpty());
    }

    @Test
    void aTearLaterThanAnnouncedIsWaitedForAndTheBreakInIsNotDroppedAndBegunAgain() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        // Announced for T0 + 5 s; her chunks were slow, so the server moves her 5.5 s after that.
        long waiting = T0 + 10 * SECOND + SECOND / 4;
        assertEquals(1, cues.views(waiting).size(), "still waiting for the tear, not dropped");
        assertEquals(BreachStage.BREAKING_IN, cues.views(waiting).get(0).stage());
        long late = T0 + 10 * SECOND + SECOND / 2;
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), late);
        WarpBreachCues.View torn = cues.views(late).get(0);
        assertEquals(BreachStage.TEAR, torn.stage());
        assertEquals(0.0, torn.q(), 1e-9);
        assertEquals(1, cues.views(late + 5 * SECOND).size(), "held five seconds past its real tear");
        assertEquals(List.of(), cues.views(late + 5 * SECOND + 1));
    }

    @Test
    void aTearThatNeverComesIsLetGoThirtySecondsPastItsTime() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100), T0);
        assertEquals(1, cues.views(T0 + 35 * SECOND).size());
        assertEquals(List.of(), cues.views(T0 + 35 * SECOND + 1), "the server said nothing more: let go");
    }

    @Test
    void aChaseCalledOffEndsTheClosingWarning() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 600, 0, 0), T0);
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 12, 0, 600, 0, 0), T0);
        cues.told(new Warp.Breach(BreachStage.FAILED, BreachRole.HOST, 41, 9, 0, 0, 0, 0), T0 + SECOND);
        assertEquals(12, cues.closing(T0 + SECOND).orElseThrow().guest(), "another ship's warning is kept");
        cues.told(new Warp.Breach(BreachStage.FAILED, BreachRole.HOST, 41, 12, 0, 0, 0, 0), T0 + 2 * SECOND);
        assertTrue(cues.closing(T0 + 2 * SECOND).isEmpty(), "her chase came to nothing before she was due");
    }

    /** The owner's order of 2026-12-29: CLOSING is the film's first 17 s, one view a chaser, its q before her tear. */
    @Test
    void closingIsAViewOfEachChaserCountingToHerOwnTear() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 340, 0, 0).staged(0, 0, 2, 96), T0);
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 12, 1, 349, 0, 0).staged(1, 1, 2, 96),
                T0);
        List<WarpBreachCues.View> views = cues.views(T0);
        assertEquals(2, views.size(), "both chasers, not only the last told");
        assertEquals(BreachStage.CLOSING, views.get(0).stage());
        assertEquals(-17.0, views.get(0).q(), 1e-9);
        assertEquals(-17.45, views.get(1).q(), 1e-9);
        assertEquals(1, views.get(1).berth());
        assertEquals(1, views.get(1).order());
        assertEquals(2, views.get(1).together());
        assertEquals(96.0, views.get(1).longest(), 1e-9);
        // Told again when her tear moved: the same view, its clock set again.
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 200, 0, 0).staged(0, 0, 2, 96),
                T0 + SECOND);
        assertEquals(-10.0, cues.views(T0 + SECOND).get(0).q(), 1e-9);
        assertEquals(2, cues.views(T0 + SECOND).size());
    }

    @Test
    void theStagingIsHandedOnFromEveryStage() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(notice(9, 100).staged(3, 1, 4, 96), T0);
        WarpBreachCues.View view = cues.views(T0).get(0);
        assertEquals(3, view.berth());
        assertEquals(1, view.order());
        assertEquals(4, view.together());
        assertEquals(96.0, view.longest(), 1e-9);
        assertEquals(false, view.away());
        cues.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0).staged(3, 1, 4, 96), T0 + 5 * SECOND);
        assertEquals(3, cues.views(T0 + 5 * SECOND).get(0).berth());
        cues.told(new Warp.Breach(BreachStage.JOINED, BreachRole.CHASER, 41, 9, 0, 0, 0, 0).staged(3, 1, 4, 96),
                T0 + 6 * SECOND);
        assertEquals(4, cues.views(T0 + 6 * SECOND).get(0).together());
    }

    /** The Movie's lost: she outran them; its q stands where it was told, and it is let go 6 s later. */
    @Test
    void sheGetsAwayIsHeldSixSecondsWithItsClockStoodStill() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.CHASER, 41, 9, 0, 340, 0, 0).staged(0, 0, 1, 96),
                T0);
        long told = T0 + 5 * SECOND;
        cues.told(new Warp.Breach(BreachStage.GOT_AWAY, BreachRole.CHASER, 41, 9, 0, 0, 0, 0).staged(0, 0, 1, 96),
                told);
        WarpBreachCues.View away = cues.views(told + 3 * SECOND).get(0);
        assertTrue(away.away());
        assertEquals(BreachStage.GOT_AWAY, away.stage());
        assertEquals(-12.0, away.q(), 1e-9, "where it stood when she got away");
        assertEquals(96.0, away.longest(), 1e-9);
        assertEquals(1, cues.views(told + 6 * SECOND).size());
        assertEquals(List.of(), cues.views(told + 6 * SECOND + 1));
        assertTrue(cues.closing(told).isEmpty(), "she is no longer closing");
    }

    /**
     * The master plan's warnings, as a line on the bridge reads them from the cues alone: the chased crew, told CLOSING
     * because their own scanner reads (the server sends CLOSING only then), see how many come and how long to the first
     * contact, and every crew of the bubble sees the breach once it is torn.
     */
    @Test
    void theClosingLineCountsTheShipsAndTheSecondsToTheFirstContact() {
        WarpBreachCues cues = new WarpBreachCues();
        assertEquals(Optional.empty(), cues.alert(T0), "nothing told, nothing said");
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 280, 0, 0), T0);
        WarpBreachAlert one = cues.alert(T0).orElseThrow();
        assertEquals(WarpBreachAlert.Kind.CLOSING, one.kind());
        assertEquals(1, one.vessels());
        assertEquals(280, one.contactTicks());
        assertEquals("VESSEL CLOSING IN SLIPSTREAM - CONTACT 14 S", one.line());
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 12, 1, 300, 0, 0), T0);
        WarpBreachAlert two = cues.alert(T0 + SECOND).orElseThrow();
        assertEquals(2, two.vessels());
        assertEquals(260, two.contactTicks(), "the first of them, a second on");
        assertEquals("2 VESSELS CLOSING IN SLIPSTREAM - CONTACT 13 S", two.line());
    }

    /** The notice five seconds ahead keeps the warning of a crew that was warned, and gives none to one not warned. */
    @Test
    void theNoticeKeepsAWarningButGivesNoneToACrewWithNoScanner() {
        WarpBreachCues warned = new WarpBreachCues();
        warned.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 9, 0, 300, 0, 0), T0);
        warned.told(new Warp.Breach(BreachStage.BREAKING_IN, BreachRole.HOST, 41, 9, 0, 100,
                Warp.Breach.STRAIN_PERMILLE, 100), T0 + 10 * SECOND);
        WarpBreachAlert still = warned.alert(T0 + 10 * SECOND).orElseThrow();
        assertEquals(WarpBreachAlert.Kind.CLOSING, still.kind());
        assertEquals("VESSEL CLOSING IN SLIPSTREAM - CONTACT 5 S", still.line());

        WarpBreachCues blind = new WarpBreachCues();
        blind.told(new Warp.Breach(BreachStage.BREAKING_IN, BreachRole.HOST, 41, 9, 0, 100,
                Warp.Breach.STRAIN_PERMILLE, 100), T0);
        assertEquals(Optional.empty(), blind.alert(T0), "a ship without a warp scanner gets no warning (the owner)");
    }

    @Test
    void theBreachIsSaidToEveryCrewOfTheBubbleOnceSheIsInAndTheChaserIsToldNeither() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(Warp.Breach.tear(BreachRole.MATE, 41, 9, 0), T0);
        WarpBreachAlert breached = cues.alert(T0 + SECOND).orElseThrow();
        assertEquals(WarpBreachAlert.Kind.BREACHED, breached.kind());
        assertEquals("WARP BUBBLE BREACHED - VESSEL IN SLIPSTREAM", breached.line());
        assertEquals(Optional.empty(), cues.alert(T0 + 6 * SECOND), "held for the film's 5 s, then the line is gone");

        WarpBreachCues chaser = new WarpBreachCues();
        chaser.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.CHASER, 41, 9, 0, 280, 0, 0), T0);
        assertEquals(Optional.empty(), chaser.alert(T0), "her own break-in is her film, not a warning");
        chaser.told(Warp.Breach.tear(BreachRole.CHASER, 41, 9, 0), T0 + 14 * SECOND);
        assertEquals(Optional.empty(), chaser.alert(T0 + 14 * SECOND));
    }

    @Test
    void aBreachOutranksAShipStillClosingAndBothAreCounted() {
        WarpBreachCues cues = new WarpBreachCues();
        cues.told(new Warp.Breach(BreachStage.CLOSING, BreachRole.HOST, 41, 12, 1, 400, 0, 0), T0);
        cues.told(Warp.Breach.tear(BreachRole.HOST, 41, 9, 0), T0);
        cues.told(Warp.Breach.tear(BreachRole.HOST, 41, 14, 2), T0);
        WarpBreachAlert alert = cues.alert(T0).orElseThrow();
        assertEquals(WarpBreachAlert.Kind.BREACHED, alert.kind());
        assertEquals(2, alert.vessels());
        assertEquals("WARP BUBBLE BREACHED - 2 VESSELS IN SLIPSTREAM", alert.line());
        assertEquals(1, alert.closing(), "and one more still closing");
    }
}
