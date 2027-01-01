package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Who is shown a far hull, and what a stealthed hull's saved shape must say: the decisions {@code FarHullRuntime} makes
 * each pass, without a server (ADR-0182 decisions 2 and 7, ADR-0171 D2).
 */
class FarHullSightTest {

    private static FarHullSight.Hull active(boolean hiddenFromViewer) {
        return new FarHullSight.Hull(true, hiddenFromViewer, false, false);
    }

    @Test
    void anActiveHullIsHiddenExactlyWhenHerStealthHidesHerFromThisViewer() {
        assertFalse(FarHullSight.hidden(active(false), false));
        // Red if a cloaked ship's far hull were drawn for someone outside her.
        assertTrue(FarHullSight.hidden(active(true), false));
    }

    @Test
    void aDormantHullIsHiddenFromEveryoneWhenHerShapeWasSavedStealthed() {
        // Nobody is aboard a dormant hull, so the viewer's own answer does not matter; her saved stamp does.
        assertTrue(FarHullSight.hidden(new FarHullSight.Hull(false, false, true, false), false));
        assertFalse(FarHullSight.hidden(new FarHullSight.Hull(false, true, false, false), false));
    }

    @Test
    void aHullAwayInWarpIsShownToNobody() {
        // Red if a hull in her corridor slot were drawn too, beside her warp.
        assertTrue(FarHullSight.hidden(new FarHullSight.Hull(true, false, false, true), false));
        assertTrue(FarHullSight.hidden(new FarHullSight.Hull(false, false, false, true), false));
    }

    @Test
    void aViewerInTheCorridorIsShownNothing() {
        // Corridor slots are 20 km apart, inside a far hull's range: red if the ships in transit saw each other.
        assertTrue(FarHullSight.hidden(active(false), true));
    }

    private static final long CHASER = 11;
    private static final long HOST = 22;
    private static final long MATE = 33;

    private static FarHullSight.BreakIn breakIn(Warp.BreachStage stage, long tornAt, boolean sameWarp) {
        return new FarHullSight.BreakIn(CHASER, HOST, Set.of(MATE), stage, tornAt, sameWarp);
    }

    @Test
    void onceTheTearIsLockedTheChasersCrewSeeTheBubbleAndItsCrewsSeeHer() {
        FarHullSight.BreakIn locked = breakIn(Warp.BreachStage.BREAKING_IN, -1, true);
        assertEquals(Set.of(HOST, MATE), FarHullSight.shownInBreach(locked, CHASER, 100));
        assertEquals(Set.of(CHASER), FarHullSight.shownInBreach(locked, HOST, 100));
        assertEquals(Set.of(CHASER), FarHullSight.shownInBreach(locked, MATE, 100));
        // Red if anybody else in the corridor were shown either: the exception is theirs alone.
        assertEquals(Set.of(), FarHullSight.shownInBreach(locked, 44, 100));
    }

    /** The owner's order of 2026-12-29: the chase is pictured from CLOSING, 17 s out, so its hulls are shown then. */
    @Test
    void fromClosingTheyAreShownToEachOtherAsOnceTheTearIsLocked() {
        FarHullSight.BreakIn closing = breakIn(Warp.BreachStage.CLOSING, -1, true);
        assertEquals(Set.of(HOST, MATE), FarHullSight.shownInBreach(closing, CHASER, 100));
        assertEquals(Set.of(CHASER), FarHullSight.shownInBreach(closing, HOST, 100));
        assertEquals(Set.of(CHASER), FarHullSight.shownInBreach(closing, MATE, 100));
    }

    /** She got away: her hull and theirs stay while the picture of it plays, 6 s from when it was told. */
    @Test
    void sheWhoGotAwayIsShownWhileHerGoingIsPictured() {
        FarHullSight.BreakIn away = breakIn(Warp.BreachStage.GOT_AWAY, 1_000, true);
        assertEquals(Set.of(HOST, MATE), FarHullSight.shownInBreach(away, CHASER, 1_000 + FarHullSight.AWAY_TICKS));
        assertEquals(Set.of(CHASER), FarHullSight.shownInBreach(away, HOST, 1_000));
        assertEquals(Set.of(), FarHullSight.shownInBreach(away, CHASER, 1_001 + FarHullSight.AWAY_TICKS));
        assertEquals(120, FarHullSight.AWAY_TICKS);
    }

    @Test
    void itEndsTwoHundredTicksAfterTheTearOrWhenItFailsOrEitherLeavesThatWarp() {
        FarHullSight.BreakIn torn = breakIn(Warp.BreachStage.JOINED, 1_000, true);
        assertEquals(Set.of(HOST, MATE), FarHullSight.shownInBreach(torn, CHASER, 1_000 + 200));
        // Red if the corridor stayed open to them once her chunks have come.
        assertEquals(Set.of(), FarHullSight.shownInBreach(torn, CHASER, 1_000 + 201));
        assertFalse(FarHullSight.open(torn, 1_000 + 201));
        assertEquals(Set.of(), FarHullSight.shownInBreach(breakIn(Warp.BreachStage.FAILED, -1, true), CHASER, 5));
        assertEquals(Set.of(), FarHullSight.shownInBreach(breakIn(Warp.BreachStage.BREAKING_IN, -1, false), HOST,
                5));
    }

    @Test
    void aHullShownInABreakInIsShownInTheCorridorButHerStealthStillHidesHer() {
        FarHullSight.Hull inSlot = new FarHullSight.Hull(true, false, false, true);
        assertTrue(FarHullSight.hidden(inSlot, true, false), "no break-in: the corridor shows nothing");
        assertFalse(FarHullSight.hidden(inSlot, true, true));
        // Red if a break-in let a ship's camouflage be seen through.
        assertTrue(FarHullSight.hidden(new FarHullSight.Hull(true, true, false, true), true, true));
        assertTrue(FarHullSight.hidden(new FarHullSight.Hull(false, false, true, true), true, true));
    }

    @Test
    void sheIsAwayFromTheSnapUntilSheIsPlacedAndWhileRecoveryCannotSayWhereSheIs() {
        Set<Warp.State> away = EnumSet.noneOf(Warp.State.class);
        for (Warp.State state : Warp.State.values()) {
            if (FarHullSight.awayInWarp(state)) {
                away.add(state);
            }
        }
        // ENGAGING is her spin-up where she is: a watcher far off still sees her until the snap.
        assertEquals(EnumSet.of(Warp.State.TRANSIT, Warp.State.DROPPING_OUT, Warp.State.ARRIVING,
                Warp.State.RECOVERING, Warp.State.QUARANTINED), away);
    }

    @Test
    void aStealthedHullsFileIsToldOnceUntilSheUncloaks() {
        FarHullSight.Keeper keeper = new FarHullSight.Keeper();
        assertEquals(FarHullSight.Keep.NOTHING, keeper.decide(7, false, true), "in plain sight: her saves are hers");
        assertEquals(FarHullSight.Keep.WRITE_SHAPE, keeper.decide(7, true, true), "restamped and saved");
        keeper.submitted(7);
        // Red without the memory: her file would be rewritten every pass she stays cloaked.
        assertEquals(FarHullSight.Keep.NOTHING, keeper.decide(7, true, true));
        assertEquals(FarHullSight.Keep.NOTHING, keeper.decide(7, false, true));
        assertEquals(FarHullSight.Keep.WRITE_SHAPE, keeper.decide(7, true, true), "cloaked again");
    }

    @Test
    void aStealthedHullWithNoShapeHeldHasHerOldFileDeleted() {
        FarHullSight.Keeper keeper = new FarHullSight.Keeper();
        // Red if a file saved in plain sight survived her cloaking and was served once she went dormant.
        assertEquals(FarHullSight.Keep.DELETE_FILE, keeper.decide(3, true, false));
    }

    @Test
    void aWriteTheQueueRefusedIsTriedAgain() {
        FarHullSight.Keeper keeper = new FarHullSight.Keeper();
        assertEquals(FarHullSight.Keep.WRITE_SHAPE, keeper.decide(4, true, true));
        // not submitted: the file queue was full
        assertEquals(FarHullSight.Keep.WRITE_SHAPE, keeper.decide(4, true, true));
    }

    @Test
    void aHullNoLongerActiveIsForgotten() {
        FarHullSight.Keeper keeper = new FarHullSight.Keeper();
        keeper.decide(5, true, true);
        keeper.submitted(5);
        keeper.retainOnly(Set.of());
        assertFalse(keeper.kept(5), "bounded by the active hulls");
        assertEquals(FarHullSight.Keep.WRITE_SHAPE, keeper.decide(5, true, true), "told again when she returns");
    }
}
