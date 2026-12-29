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
        assertEquals(List.of(), cues.views(T0), "closing is no break-in yet");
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
}
