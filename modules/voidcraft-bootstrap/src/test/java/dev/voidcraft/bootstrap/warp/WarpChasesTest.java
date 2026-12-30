package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Refusal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 C4 as the owner ordered it on 2026-12-29, after the Movie: who is pursuing whom; a chase is staged from
 * the moment its catch is solved and told for {@link ChaseBerths#APPROACH_TICKS} before its tear; those who come in
 * together each have their own tick on the Movie's beat and their own berth; she who outruns a chase told gets away.
 */
class WarpChasesTest {

    private static final ShipKey HER = new ShipKey(9);
    private static final ShipKey ONE = new ShipKey(11);
    private static final ShipKey TWO = new ShipKey(12);
    private static final ShipKey THREE = new ShipKey(13);
    private static final ShipKey FOUR = new ShipKey(14);
    private static final ShipKey FIVE = new ShipKey(15);
    /** Her arrival: every catch below is well before it. */
    private static final long ARRIVAL = 10_000;
    private static final long APPROACH = ChaseBerths.APPROACH_TICKS;

    /** The lane as a test sets it: every ship her own host, Warp, nobody in the bubble yet, every hull 95.2 m long. */
    private static class Lanes implements WarpChases.Lanes {
        Map<ShipKey, ShipKey> leaders = Map.of();
        long arrival = ARRIVAL;
        Set<ShipKey> underWay = Set.of();
        Warp.Kind kind = Warp.Kind.NORMAL;
        int behindAlready;

        @Override
        public ShipKey hostOf(ShipKey chased) {
            return leaders.getOrDefault(chased, chased);
        }

        @Override
        public Long arrivalOf(ShipKey host) {
            return host.equals(HER) ? arrival : null;
        }

        @Override
        public boolean underWay(ShipKey chaser) {
            return underWay.contains(chaser);
        }

        @Override
        public Warp.Kind kindOf(ShipKey host) {
            return kind;
        }

        @Override
        public int onSide(ShipKey host, BubbleSlots.Side side) {
            return side == BubbleSlots.Side.BEHIND ? behindAlready : 0;
        }

        @Override
        public double lengthOf(ShipKey ship) {
            return 95.2;
        }
    }

    private static SlipstreamSolve.Catch at(long tick) {
        return new SlipstreamSolve.Catch(true, tick, 500, Refusal.NONE);
    }

    private static SlipstreamSolve.Catch refused(Refusal why) {
        return new SlipstreamSolve.Catch(false, 0, 0, why);
    }

    private static WarpChases chasing(ShipKey... chasers) {
        WarpChases chases = new WarpChases();
        for (ShipKey chaser : chasers) {
            chases.pursue(chaser, HER, 3, BubbleSlots.Side.BEHIND, 0);
        }
        return chases;
    }

    private static WarpChases.Planned plan(WarpChases chases, long now) {
        return chases.plan(new Lanes(), now);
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

    /** The Movie's 17 s: a catch made at once is still told from its solve and torn 340 ticks later. */
    @Test
    void aTearComesNoSoonerThanSeventeenSecondsAfterHerCatchIsSolved() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(900), 900);
        WarpChases.Planned planned = plan(chases, 900);
        assertEquals(1, planned.staged().size(), "staged from the solve");
        WarpChases.Tear tear = planned.staged().get(0);
        assertEquals(HER, tear.host());
        assertEquals(900 + APPROACH, tear.tick());
        assertEquals(List.of(ONE), tear.chasers());
        assertEquals(List.of(), planned.locked());
        assertEquals(Warp.ChaseJoin.PURSUING, chases.of(ONE).orElseThrow().join(), "closing, not yet locked");
        assertEquals(List.of(), plan(chases, 900 + APPROACH - WarpChases.NOTICE_TICKS - 1).locked());
        WarpChases.Planned lock = plan(chases, 900 + APPROACH - WarpChases.NOTICE_TICKS);
        assertEquals(List.of(), lock.staged());
        assertEquals(1, lock.locked().size(), "locked and journalled 100 ticks ahead");
        assertEquals(Warp.ChaseJoin.BREAKING_IN, chases.of(ONE).orElseThrow().join());
        assertEquals(900 + APPROACH, chases.of(ONE).orElseThrow().tearTick());
        assertEquals(List.of(), plan(chases, 1_200).locked(), "locked once");
        assertEquals(List.of(), chases.due(900 + APPROACH - 1));
        assertEquals(1, chases.due(900 + APPROACH).size());
        assertEquals(List.of(), chases.due(900 + APPROACH + 1), "made once");
    }

    @Test
    void aCatchLaterThanTheApproachKeepsItsOwnTick() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(2_000), 900);
        assertEquals(2_000, plan(chases, 900).staged().get(0).tick());
    }

    @Test
    void aCatchStagedMovesOnlyLaterAndIsLockedWhereItLastStood() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(900), 900);
        plan(chases, 900);
        chases.solved(ONE, at(1_400), 1_000);
        plan(chases, 1_000);
        assertEquals(1_400, chases.staged().get(0).tick(), "she slowed: later");
        chases.solved(ONE, at(1_000), 1_020);
        plan(chases, 1_020);
        assertEquals(1_400, chases.staged().get(0).tick(), "never sooner than told");
        plan(chases, 1_300);
        chases.solved(ONE, at(1_600), 1_320);
        assertEquals(1_400, chases.of(ONE).orElseThrow().tearTick(), "a lock is not moved by a later solve");
    }

    /** One after another: the first's tick, then each on the Movie's beat for the way they fly. */
    @Test
    void eachChaserOfOneTearHasHerOwnTickOnTheMoviesBeat() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            WarpChases chases = new WarpChases();
            chases.pursue(ONE, HER, 1, BubbleSlots.Side.BEHIND, 0);
            chases.pursue(TWO, HER, 1, BubbleSlots.Side.ABOVE, 1);
            chases.pursue(THREE, HER, 1, BubbleSlots.Side.BELOW, 2);
            for (ShipKey chaser : List.of(ONE, TWO, THREE)) {
                chases.solved(chaser, at(900), 900);
            }
            Lanes lanes = new Lanes();
            lanes.kind = kind;
            WarpChases.Tear tear = chases.plan(lanes, 900).staged().get(0);
            assertEquals(List.of(ONE, TWO, THREE), tear.chasers(), "in the order they were ordered");
            for (int order = 0; order < 3; order++) {
                ShipKey chaser = tear.chasers().get(order);
                assertEquals(order, tear.seat(chaser).order());
                assertEquals(3, tear.seat(chaser).together());
                assertEquals(900 + APPROACH + ChaseBerths.beat(kind, order), tear.tickOf(chaser), kind.name());
            }
            chases.plan(lanes, 900 + APPROACH - WarpChases.NOTICE_TICKS);
            assertEquals(900 + APPROACH + ChaseBerths.beat(kind, 2), chases.of(THREE).orElseThrow().tearTick());
            assertEquals(List.of(), chases.due(900 + APPROACH + ChaseBerths.beat(kind, 2) - 1), "the last not yet");
            assertEquals(1, chases.due(900 + APPROACH + ChaseBerths.beat(kind, 2)).size());
        }
    }

    /** Behind, above, below, behind, behind: five take the Movie's berths 0 to 4, and the longest is rounded up. */
    @Test
    void fiveTakeTheMoviesFiveBerths() {
        WarpChases chases = new WarpChases();
        List<ShipKey> five = List.of(ONE, TWO, THREE, FOUR, FIVE);
        List<BubbleSlots.Side> sides = List.of(BubbleSlots.Side.BEHIND, BubbleSlots.Side.ABOVE,
                BubbleSlots.Side.BELOW, BubbleSlots.Side.BEHIND, BubbleSlots.Side.BEHIND);
        for (int i = 0; i < 5; i++) {
            chases.pursue(five.get(i), HER, 1, sides.get(i), i);
            chases.solved(five.get(i), at(900), 900);
        }
        WarpChases.Tear tear = plan(chases, 900).staged().get(0);
        for (int i = 0; i < 5; i++) {
            assertEquals(i, tear.seat(five.get(i)).berth());
            assertEquals(96, tear.seat(five.get(i)).longest());
            assertEquals(5, tear.seat(five.get(i)).together());
        }
    }

    @Test
    void aGuestAlreadyOnHerSideMovesHerToTheNextBerthThere() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(900), 900);
        Lanes lanes = new Lanes();
        lanes.behindAlready = 1;
        assertEquals(ChaseBerths.of(0, 1), chases.plan(lanes, 900).staged().get(0).seat(ONE).berth());
    }

    @Test
    void noMoreThanFiveComeInOneTear() {
        WarpChases chases = new WarpChases();
        for (int i = 0; i < 6; i++) {
            ShipKey chaser = new ShipKey(30 + i);
            chases.pursue(chaser, HER, 1, BubbleSlots.Side.BEHIND, i);
            chases.solved(chaser, at(900), 900);
        }
        WarpChases.Tear tear = plan(chases, 900).staged().get(0);
        assertEquals(ChaseBerths.MOST, tear.chasers().size());
        assertTrue(chases.tearOf(new ShipKey(35)).isEmpty(), "the sixth waits for the next tear");
    }

    /** Once told, those of a tear stay its: one solved later waits for the next. */
    @Test
    void aTearsChasersAreFixedFromItsFirstCue() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(900), 900);
        plan(chases, 900);
        chases.solved(TWO, at(1_000), 1_000);
        assertEquals(List.of(), plan(chases, 1_000).staged());
        assertEquals(List.of(ONE), chases.staged().get(0).chasers());
        plan(chases, 1_140);
        chases.due(900 + APPROACH);
        WarpChases.Planned next = plan(chases, 1_240);
        assertEquals(List.of(TWO), next.staged().get(0).chasers());
        assertEquals(1_240 + APPROACH, next.staged().get(0).tick(),
                "17 s from when she is staged and first told CLOSING, not 100 ticks from her solve's 17 s");
    }

    /** A chaser already under way and not yet solved is waited for, no longer than the window. */
    @Test
    void aSecondChaserUnderWayIsWaitedForAndComesInTheSameTear() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_000), 1_000);
        Lanes lanes = new Lanes();
        lanes.underWay = Set.of(TWO);
        assertEquals(List.of(), chases.plan(lanes, 1_000).staged(), "the second is under way and not yet solved");
        chases.solved(TWO, at(1_020), 1_020);
        WarpChases.Tear tear = chases.plan(lanes, 1_020).staged().get(0);
        assertEquals(List.of(ONE, TWO), tear.chasers());
        assertEquals(1_020 + APPROACH, tear.tick(), "never sooner than 17 s after the last of them was solved");
    }

    @Test
    void oneUnderWayIsWaitedForNoLongerThanTheWindow() {
        WarpChases chases = chasing(ONE, TWO);
        chases.solved(ONE, at(1_000), 1_000);
        Lanes lanes = new Lanes();
        lanes.underWay = Set.of(TWO);
        assertEquals(List.of(), chases.plan(lanes, 1_000 + WarpChases.WINDOW_TICKS - 1).staged());
        WarpChases.Tear tear = chases.plan(lanes, 1_000 + WarpChases.WINDOW_TICKS).staged().get(0);
        assertEquals(List.of(ONE), tear.chasers());
        // CLOSING is first told when she is staged: 17 s from then, not from her catch 200 ticks before.
        assertEquals(1_000 + WarpChases.WINDOW_TICKS + APPROACH, tear.tick(),
                "red if waiting for the other cut CLOSING short of 17 s");
    }

    /** CATCH_TOO_LATE reckons with the approach: a catch made now is torn no sooner than 17 s from now. */
    @Test
    void aTearThatWouldComeTooNearHerArrivalIsNotStagedAndTheLastLeftOut() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(900), 900);
        Lanes lanes = new Lanes();
        lanes.arrival = 900 + APPROACH + SlipstreamSolve.JOIN_MIN_TICKS - 1;
        assertEquals(List.of(), chases.plan(lanes, 900).staged());
        assertEquals(900 + APPROACH, chases.notBefore(ONE, 900));

        WarpChases two = new WarpChases();
        two.pursue(ONE, HER, 1, BubbleSlots.Side.BEHIND, 0);
        two.pursue(TWO, HER, 1, BubbleSlots.Side.ABOVE, 1);
        two.solved(ONE, at(900), 900);
        two.solved(TWO, at(900), 900);
        Lanes tight = new Lanes();
        tight.arrival = 900 + APPROACH + SlipstreamSolve.JOIN_MIN_TICKS + ChaseBerths.beat(Warp.Kind.NORMAL, 1) - 1;
        WarpChases.Tear tear = two.plan(tight, 900).staged().get(0);
        assertEquals(List.of(ONE), tear.chasers(), "the second's own tick would be too late");
        assertEquals(1, tear.seat(ONE).together());
    }

    @Test
    void notBeforeIsHerOwnTickOnceStagedAndSeventeenSecondsFromHerFirstSolveBefore() {
        WarpChases chases = chasing(ONE);
        assertEquals(500 + APPROACH, chases.notBefore(ONE, 500), "never solved: from now");
        chases.solved(ONE, at(900), 900);
        assertEquals(960 + APPROACH, chases.notBefore(ONE, 960),
                "not staged yet: CLOSING would be told from now, so 17 s from now");
        chases.pursue(TWO, HER, 1, BubbleSlots.Side.ABOVE, 1);
        chases.solved(TWO, at(900), 900);
        plan(chases, 900);
        assertEquals(900 + APPROACH + ChaseBerths.beat(Warp.Kind.NORMAL, 1), chases.notBefore(TWO, 1_000));
    }

    /** The Movie's lost: a chase told, refused for speed for 5 s while both are in warp, is let go as GOT_AWAY. */
    @Test
    void sheGetsAwayFromAChaseToldThatIsOutrunForFiveSeconds() {
        for (Refusal why : List.of(Refusal.SHE_IS_FASTER, Refusal.NOT_FASTER, Refusal.CATCH_TOO_LATE)) {
            WarpChases chases = chasing(ONE);
            chases.solved(ONE, at(900), 900);
            plan(chases, 900);
            chases.toldTo(ONE, HER, 900 + APPROACH);
            chases.toldTo(ONE, ONE, 900 + APPROACH);
            chases.solved(ONE, refused(why), 1_000);
            chases.solved(ONE, refused(why), 1_020);
            assertEquals(Warp.ChaseJoin.PURSUING, chases.of(ONE).orElseThrow().join(), "she may still go faster");
            chases.solved(ONE, at(1_300), 1_040);
            chases.solved(ONE, refused(why), 1_060);
            chases.solved(ONE, refused(why), 1_159);
            assertEquals(List.of(), chases.ended(), "caught again in between: counted from 1,060");
            chases.solved(ONE, refused(why), 1_160);
            List<WarpChases.Ended> ended = chases.ended();
            assertEquals(1, ended.size(), why.name());
            assertEquals(WarpChases.Tell.GOT_AWAY, ended.get(0).tell());
            assertEquals(Set.of(HER, ONE), ended.get(0).toldTo(), "the same crews that were told");
            assertEquals(Warp.ChaseJoin.FAILED, chases.of(ONE).orElseThrow().join());
            assertEquals(why, chases.of(ONE).orElseThrow().why());
            assertEquals(List.of(), chases.staged(), "nothing of it is staged");
        }
    }

    @Test
    void aChaseNeverToldIsNotLostButWaitsOnAndOneAheadOfHerIsNotOutrun() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, refused(Refusal.SHE_IS_FASTER), 0);
        chases.solved(ONE, refused(Refusal.SHE_IS_FASTER), 1_000);
        assertEquals(Warp.ChaseJoin.PURSUING, chases.of(ONE).orElseThrow().join());
        assertEquals(List.of(), chases.ended());
        WarpChases ahead = chasing(TWO);
        ahead.solved(TWO, at(900), 900);
        plan(ahead, 900);
        ahead.toldTo(TWO, HER, 1_240);
        ahead.solved(TWO, refused(Refusal.AHEAD_OF_HER), 1_000);
        ahead.solved(TWO, refused(Refusal.AHEAD_OF_HER), 1_200);
        assertEquals(List.of(), ahead.ended());
    }

    @Test
    void aChaseToldThatEndsWhilePursuingIsCalledOffToEveryCrewToldAndOnlyThem() {
        WarpChases cancelled = chasing(ONE);
        cancelled.solved(ONE, at(900), 900);
        plan(cancelled, 900);
        cancelled.toldTo(ONE, ONE, 1_240);
        cancelled.toldTo(ONE, HER, 1_240);
        cancelled.cancel(ONE);
        List<WarpChases.Ended> ended = cancelled.ended();
        assertEquals(1, ended.size());
        assertEquals(WarpChases.Tell.CLOSING_CALLED_OFF, ended.get(0).tell());
        assertEquals(Set.of(ONE, HER), ended.get(0).toldTo());
        assertEquals(1, ended.get(0).tear().orElseThrow().seat(ONE).together(), "with her staging");
        assertEquals(List.of(), cancelled.ended(), "each ending given once");
        assertEquals(List.of(), cancelled.staged());

        WarpChases replaced = chasing(ONE);
        replaced.solved(ONE, at(900), 900);
        plan(replaced, 900);
        replaced.toldTo(ONE, ONE, 1_240);
        replaced.pursue(ONE, new ShipKey(40), 5, BubbleSlots.Side.ABOVE, 30);
        assertEquals(1, replaced.ended().size(), "a new order calls off what the old one told");

        WarpChases never = chasing(ONE);
        never.solved(ONE, at(900), 900);
        never.cancel(ONE);
        assertEquals(List.of(), never.ended(), "nobody was told she came");
    }

    @Test
    void aBreakInLockedThatEndsBeforeHerMoveIsToldAsFailedAndTheOthersKeepTheirTurns() {
        WarpChases chases = new WarpChases();
        chases.pursue(ONE, HER, 1, BubbleSlots.Side.BEHIND, 0);
        chases.pursue(TWO, HER, 1, BubbleSlots.Side.ABOVE, 1);
        chases.pursue(THREE, HER, 1, BubbleSlots.Side.BELOW, 2);
        for (ShipKey chaser : List.of(ONE, TWO, THREE)) {
            chases.solved(chaser, at(900), 900);
        }
        plan(chases, 900);
        plan(chases, 1_140);
        chases.cancel(ONE);
        chases.failed(TWO, Refusal.BUBBLE_FULL);
        List<WarpChases.Ended> ended = chases.ended();
        assertEquals(List.of(ONE, TWO), ended.stream().map(e -> e.pursuit().chaser()).toList());
        assertTrue(ended.stream().allMatch(e -> e.tell() == WarpChases.Tell.BREAK_IN_FAILED));
        assertEquals(1_240 + ChaseBerths.beat(Warp.Kind.NORMAL, 2), chases.of(THREE).orElseThrow().tearTick(),
                "the third keeps her own turn");
        assertEquals(2, chases.tearOf(THREE).orElseThrow().seat(THREE).order());
        assertEquals(3, chases.tearOf(THREE).orElseThrow().seat(THREE).together(), "as told");
    }

    @Test
    void herStagingIsKeptPastTheTearUntilHerPursuitEnds() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(900), 900);
        plan(chases, 900);
        plan(chases, 1_140);
        chases.due(1_240);
        chases.joined(ONE);
        assertEquals(List.of(ONE), chases.tearOf(ONE).orElseThrow().chasers(), "JOINED is told with it");
        chases.cancel(ONE);
        assertTrue(chases.tearOf(ONE).isEmpty());
    }

    @Test
    void oneWhoHasCaughtUpKeepsHerCatchThoughSheHasGoneBy() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, at(1_000), 1_000);
        chases.solved(ONE, refused(Refusal.AHEAD_OF_HER), 1_020);
        assertEquals(1_000, chases.of(ONE).orElseThrow().solved().orElseThrow().catchTick());
        assertEquals(1, plan(chases, 1_020).staged().size());
    }

    @Test
    void aRefusedSolveIsKeptForTheScreenAndBreaksNobodyIn() {
        WarpChases chases = chasing(ONE);
        chases.solved(ONE, refused(Refusal.SHE_IS_FASTER), 20);
        assertEquals(Refusal.SHE_IS_FASTER, chases.of(ONE).orElseThrow().solved().orElseThrow().why());
        assertEquals(List.of(), plan(chases, 20_000).staged());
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
        assertEquals(List.of(), plan(chases, 950).staged(), "neither breaks in again");
    }

    @Test
    void chasersOfAFollowerBreakIntoHerLeadersBubble() {
        WarpChases chases = new WarpChases();
        ShipKey follower = new ShipKey(20);
        chases.pursue(ONE, follower, 3, BubbleSlots.Side.BELOW, 0);
        chases.solved(ONE, at(900), 900);
        Lanes lanes = new Lanes();
        lanes.leaders = Map.of(follower, HER);
        assertEquals(HER, chases.plan(lanes, 900).staged().get(0).host());
    }
}
