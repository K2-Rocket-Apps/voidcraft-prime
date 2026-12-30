package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187: what {@code /voidcraftdev warp <ship> inspect} says of a chase, so a live run can see what is held. */
class WarpInspectionChaseTest {

    private static final ShipKey HER = new ShipKey(9);
    private static final ShipKey HIM = new ShipKey(11);
    private static final ShipKey OTHER = new ShipKey(12);

    @Test
    void aShipWithNothingOfAChaseSaysSo() {
        assertEquals("chase: none; break-in none kept; bubble none; join move none; chased by nobody",
                WarpInspection.chaseLine(Optional.empty(), false, Optional.empty(), Optional.empty(), false,
                        List.of()));
    }

    @Test
    void aPursuitIsNamedWithWhatWasToldAndWhatIsHeld() {
        var pursuit = new WarpChases.Pursuit(HER, HIM, 2, BubbleSlots.Side.ABOVE, 40, Warp.ChaseJoin.BREAKING_IN,
                Optional.empty(), 1_300, Refusal.NONE);
        var bubble = new WarpRecord.Bubble(HIM, 5, BubbleSlots.Side.ABOVE, 0, 0, 30, 0);
        assertEquals("chase: BREAKING_IN on " + HIM + " (handle 2, above), closing told, tear at 1300, why NONE;"
                        + " break-in TEAR kept; bubble " + HIM + " above rank 0; join move held; chased by " + OTHER,
                WarpInspection.chaseLine(Optional.of(pursuit), true, Optional.of(Warp.BreachStage.TEAR),
                        Optional.of(bubble), true, List.of(OTHER)));
    }

    @Test
    void aFailedPursuitSaysWhy() {
        var pursuit = new WarpChases.Pursuit(HER, HIM, 1, BubbleSlots.Side.BEHIND, 40, Warp.ChaseJoin.FAILED,
                Optional.empty(), 0, Refusal.NOT_FASTER);
        assertEquals("chase: FAILED on " + HIM + " (handle 1, behind), closing not told, tear at 0, why NOT_FASTER"
                        + " (her warp is as high as yours); break-in none kept; bubble none; join move none;"
                        + " chased by nobody",
                WarpInspection.chaseLine(Optional.of(pursuit), false, Optional.empty(), Optional.empty(), false,
                        List.of()));
    }

    @Test
    void theServerLogGivesARefusalInHerCrewsWords() {
        assertEquals("", WarpRuntime.words(Refusal.NONE));
        assertEquals(" (her warp is as high as yours; raise your warp factor)", WarpRuntime.words(Refusal.NOT_FASTER));
        assertEquals(" (the drive is already placing her; it cannot be stopped now)",
                WarpRuntime.words(Refusal.TOO_LATE));
    }

    /** A solve is logged when its answer changes, not every second it stays the same. */
    @Test
    void aSolveIsLoggedWhenItsAnswerChanges() {
        dev.voidcraft.domain.warp.SlipstreamSolve.Catch ahead = dev.voidcraft.domain.warp.SlipstreamSolve.solve(
                new dev.voidcraft.domain.warp.SlipstreamSolve.Run(0, 100, 1.0), 5,
                new dev.voidcraft.domain.warp.SlipstreamSolve.Run(0, 300, 1.4), 7, 0);
        dev.voidcraft.domain.warp.SlipstreamSolve.Catch caught = dev.voidcraft.domain.warp.SlipstreamSolve.solve(
                new dev.voidcraft.domain.warp.SlipstreamSolve.Run(40, 400, 1.0), 5,
                new dev.voidcraft.domain.warp.SlipstreamSolve.Run(40, 400, 1.4), 7, 40);
        assertEquals(Optional.of("solved: AHEAD_OF_HER" + WarpRuntime.words(Refusal.AHEAD_OF_HER)),
                WarpRuntime.solvedLine(Optional.empty(), ahead));
        assertEquals(Optional.empty(), WarpRuntime.solvedLine(Optional.of(ahead), ahead));
        assertEquals(Optional.of("solved: catch at 40 (400 permille)"),
                WarpRuntime.solvedLine(Optional.of(ahead), caught));
        assertEquals(Optional.empty(), WarpRuntime.solvedLine(Optional.of(caught), caught));
    }
}
