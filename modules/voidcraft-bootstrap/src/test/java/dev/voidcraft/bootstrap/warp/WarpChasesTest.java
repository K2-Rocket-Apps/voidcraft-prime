package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ADR-0187 C4: who is pursuing whom, and when each group of them breaks in. */
class WarpChasesTest {

    private static final ShipKey HER = new ShipKey(9);
    private static final ShipKey ONE = new ShipKey(11);
    private static final ShipKey TWO = new ShipKey(12);
    private static final ShipKey THREE = new ShipKey(13);
    /** Her arrival: every catch below is well before it. */
    private static final long ARRIVAL = 10_000;

    private static SlipstreamSolve.Catch at(long tick) {
        return new SlipstreamSolve.Catch(true, tick, 500, Refusal.NONE);
    }

    private static WarpChases chasing(ShipKey... chasers) {
        WarpChases chases = new WarpChases();
        for (ShipKey chaser : chasers) {
            chases.pursue(chaser, HER, 3, BubbleSlots.Side.BEHIND, 0);
        }
        return chases;
    }

    private static List<WarpChases.Tear> plan(WarpChases chases, long now) {
        return chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, now);
    }

    @Test
    void aPursuitIsHeldWithItsHandleAndSide() {
        WarpChases chases = chasing(ONE);
        WarpChases.Pursuit pursuit = chases.of(ONE).orElseThrow();
        assertEquals(HER, pursuit.chased());
        assertEquals(3, pursuit.handle());
        assertEquals(BubbleSlots.Side.BEHIND, pursuit.side());
        assertEquals(Warp.ChaseJoin.PURSUING, pursuit.join());
        chases.cancel(ONE);
        assertTrue(chases.of(ONE).isEmpty());
    }

    @Test
    void theTearIsAnnouncedAHundredTicksAheadAndMadeOnItsTick() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(1_000), 0);
        assertEquals(List.of(), plan(chases, 800), "not yet: more than its notice ahead");
        List<WarpChases.Tear> told = plan(chases, 900);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_000, List.of(ONE))), told);
        assertEquals(Warp.ChaseJoin.BREAKING_IN, chases.of(ONE).orElseThrow().join());
        assertEquals(1_000, chases.of(ONE).orElseThrow().tearTick());
        assertEquals(List.of(), plan(chases, 920), "told once");
        assertEquals(List.of(), chases.due(999));
        assertEquals(List.of(new WarpChases.Tear(HER, 1_000, List.of(ONE))), chases.due(1_000));
        assertEquals(List.of(), chases.due(1_001), "made once");
    }

    @Test
    void theChasedCrewAreToldOnceThatAShipIsClosing() {
        WarpChases chases = chasing(ONE);
        assertEquals(List.of(), chases.closing(), "nothing solved yet");
        chases.solved(ONE, at(1_000), 0);
        List<WarpChases.Pursuit> closing = chases.closing();
        assertEquals(1, closing.size());
        assertEquals(ONE, closing.get(0).chaser());
        assertEquals(1_000, closing.get(0).solved().orElseThrow().catchTick());
        chases.toldClosing(ONE);
        assertEquals(List.of(), chases.closing(), "told once");
        chases.cancel(ONE);
        chases.pursue(ONE, HER, 3, BubbleSlots.Side.BEHIND, 10);
        chases.solved(ONE, at(1_200), 20);
        assertEquals(1, chases.closing().size(), "a new chase is told again");
    }

    @Test
    void closingIsAskedForAgainUntilItHasReallyBeenTold() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(1_000), 0);
        assertEquals(1, chases.closing().size());
        // Her scanner did not read on that pass, so nothing was sent: she is still to be told.
        assertEquals(1, chases.closing().size(), "not marked told by being asked");
        chases.toldClosing(ONE);
        assertEquals(List.of(), chases.closing());
        assertEquals(List.of(), chases.ended(), "told, and nothing has ended");
    }

    @Test
    void aPursuitToldClosingThatEndsWhilePursuingIsCalledOffToTheChasedCrew() {
        WarpChases cancelled = chasing(ONE);
        cancelled.solved(ONE, at(1_000), 0);
        cancelled.toldClosing(ONE);
        cancelled.cancel(ONE);
        List<WarpChases.Ended> ended = cancelled.ended();
        assertEquals(1, ended.size());
        assertEquals(WarpChases.Tell.CLOSING_CALLED_OFF, ended.get(0).tell());
        assertEquals(ONE, ended.get(0).pursuit().chaser());
        assertEquals(HER, ended.get(0).pursuit().chased());
        assertEquals(List.of(), cancelled.ended(), "each ending given once");

        WarpChases failed = chasing(ONE);
        failed.solved(ONE, at(1_000), 0);
        failed.toldClosing(ONE);
        failed.failed(ONE, Refusal.NOT_AT_LEG_START);
        assertEquals(List.of(WarpChases.Tell.CLOSING_CALLED_OFF),
                failed.ended().stream().map(WarpChases.Ended::tell).toList());

        WarpChases replaced = chasing(ONE);
        replaced.solved(ONE, at(1_000), 0);
        replaced.toldClosing(ONE);
        replaced.pursue(ONE, new ShipKey(40), 5, BubbleSlots.Side.ABOVE, 30);
        List<WarpChases.Ended> was = replaced.ended();
        assertEquals(1, was.size(), "a new order calls off the warning the old one gave");
        assertEquals(HER, was.get(0).pursuit().chased());
    }

    @Test
    void aPursuitNeverToldClosingEndsWithNothingToTell() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(1_000), 0);
        chases.closing();
        chases.cancel(ONE);
        assertEquals(List.of(), chases.ended(), "her crew were never told she came");
    }

    @Test
    void aBreakInToldThatEndsBeforeHerMoveIsToldAsFailed() {
        WarpChases chases = chasing(ONE, TWO, THREE);
        for (ShipKey chaser : List.of(ONE, TWO, THREE)) {
            chases.solved(chaser, at(1_000), 0);
        }
        plan(chases, 900);
        // Her warp ended (cleanUp cancels her), another's chase failed, the third got in.
        chases.cancel(ONE);
        chases.failed(TWO, Refusal.BUBBLE_FULL);
        chases.joined(THREE);
        chases.cancel(THREE);
        List<WarpChases.Ended> ended = chases.ended();
        assertEquals(List.of(ONE, TWO), ended.stream().map(e -> e.pursuit().chaser()).toList());
        assertTrue(ended.stream().allMatch(e -> e.tell() == WarpChases.Tell.BREAK_IN_FAILED));
    }

    @Test
    void aBreakInIsNeverToldWithLessThanItsNotice() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(950), 940);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_040, List.of(ONE))), plan(chases, 940));
    }

    @Test
    void chasersCaughtUpWithinTenSecondsBreakInTogetherOnTheLatest() {
        WarpChases chases = chasing(ONE, TWO, THREE);
        chases.solved(ONE, at(1_000), 0);
        chases.solved(TWO, at(1_150), 0);
        chases.solved(THREE, at(1_300), 0);
        assertEquals(List.of(), plan(chases, 900), "the group's tear is the latest of the window, 1,150");
        List<WarpChases.Tear> told = plan(chases, 1_050);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_150, List.of(ONE, TWO))), told);
        assertEquals(Warp.ChaseJoin.PURSUING, chases.of(THREE).orElseThrow().join(), "the next break-in");
    }

    @Test
    void oneWhoHasCaughtUpWaitsAlongsideForHerGroupAndIsNotCountedAhead() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_000), 0);
        chases.solved(TWO, at(1_180), 0);
        // Past her own catch she has drawn level and gone by: still caught, waiting for her group.
        chases.solved(ONE, new SlipstreamSolve.Catch(false, 0, 0, Refusal.AHEAD_OF_HER), 1_020);
        assertEquals(1_000, chases.of(ONE).orElseThrow().solved().orElseThrow().catchTick());
        assertEquals(List.of(new WarpChases.Tear(HER, 1_180, List.of(ONE, TWO))), plan(chases, 1_080));
    }

    @Test
    void aBreakInTooCloseToHerArrivalLeavesOutTheLastUntilItFits() {
        WarpChases chases = new WarpChases();
        chases.pursue(ONE, HER, 3, BubbleSlots.Side.BEHIND, 0);
        chases.pursue(TWO, HER, 4, BubbleSlots.Side.ABOVE, 0);
        chases.solved(ONE, at(9_700), 0);
        chases.solved(TWO, at(9_850), 0);
        // Her arrival less the 10 s a join needs is 9,800: the second does not fit, the first breaks in alone.
        assertEquals(List.of(new WarpChases.Tear(HER, 9_700, List.of(ONE))), plan(chases, 9_600));
    }

    @Test
    void aBreakInLockedIsNotMovedByALaterSolve() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(1_000), 0);
        plan(chases, 900);
        chases.solved(ONE, at(1_200), 920);
        assertEquals(1_000, chases.of(ONE).orElseThrow().tearTick());
    }

    @Test
    void aRefusedSolveIsKeptForTheScreenAndBreaksNobodyIn() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, new SlipstreamSolve.Catch(false, 0, 0, Refusal.SHE_IS_FASTER), 20);
        assertEquals(Refusal.SHE_IS_FASTER, chases.of(ONE).orElseThrow().solved().orElseThrow().why());
        assertEquals(List.of(), plan(chases, 20_000));
    }

    @Test
    void failedAndJoinedAreSaidAndEndThePursuitsPart() {
        WarpChases chases = chasing(ONE, TWO);
        chases.failed(ONE, Refusal.BUBBLE_FULL);
        chases.joined(TWO);
        assertEquals(Warp.ChaseJoin.FAILED, chases.of(ONE).orElseThrow().join());
        assertEquals(Refusal.BUBBLE_FULL, chases.of(ONE).orElseThrow().why());
        assertEquals(Warp.ChaseJoin.IN_BUBBLE, chases.of(TWO).orElseThrow().join());
        chases.solved(ONE, at(1_000), 0);
        chases.solved(TWO, at(1_000), 0);
        assertEquals(List.of(), plan(chases, 950), "neither breaks in again");
    }

    @Test
    void chasersOfAFollowerBreakIntoHerLeadersBubble() {
        WarpChases chases = new WarpChases();
        ShipKey follower = new ShipKey(20);
        chases.pursue(ONE, follower, 3, BubbleSlots.Side.BELOW, 0);
        chases.solved(ONE, at(1_000), 0);
        List<WarpChases.Tear> told = chases.plan(ship -> ship.equals(follower) ? HER : ship,
                Map.of(HER, ARRIVAL)::get, 900);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_000, List.of(ONE))), told);
    }

    /**
     * Seen live (2026-12-29): two chasers went together, the second 8 ticks behind the first on her formation beat;
     * the first caught the Kestrel at once and her tear was locked before the second had even left, who then broke in
     * by a tear of her own 101 ticks later. One under way but not yet solved is waited for, within the window.
     */
    @Test
    void aSecondChaserAlreadyUnderWayIsWaitedForAndBreaksInWithTheFirst() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_005), 1_000);
        java.util.function.Predicate<ShipKey> underWay = ship -> ship.equals(TWO);
        assertEquals(List.of(), chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, underWay, 1_000),
                "the second is under way and not yet solved");
        chases.solved(TWO, at(1_012), 1_020);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_120, List.of(ONE, TWO))),
                chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, underWay, 1_020));
    }

    @Test
    void oneUnderWayIsWaitedForNoLongerThanTheWindow() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_005), 1_000);
        java.util.function.Predicate<ShipKey> underWay = ship -> ship.equals(TWO);
        long last = 1_005 + WarpChases.WINDOW_TICKS - WarpChases.NOTICE_TICKS;
        assertEquals(List.of(), chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, underWay, last - 1));
        assertEquals(List.of(new WarpChases.Tear(HER, last + WarpChases.NOTICE_TICKS, List.of(ONE))),
                chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, underWay, last));
    }

    @Test
    void oneNotUnderWayIsNotWaitedFor() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_005), 1_000);
        assertEquals(List.of(new WarpChases.Tear(HER, 1_100, List.of(ONE))),
                chases.plan(ship -> ship, Map.of(HER, ARRIVAL)::get, ship -> false, 1_000),
                "the second is still charging: she may never go");
    }
}
