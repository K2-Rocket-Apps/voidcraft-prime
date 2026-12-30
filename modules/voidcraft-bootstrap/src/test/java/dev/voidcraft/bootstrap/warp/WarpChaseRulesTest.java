package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: the decisions {@code WarpRuntime}'s chase makes, each in the one place the runtime asks for it: whether a
 * SLIPSTREAM order is taken, who of a tear comes into a bubble and where, whether a held join is still made, how a
 * guest is timed when she boards, what a formation does when its leader breaks away, and who is told which cue.
 */
class WarpChaseRulesTest {

    private static final ShipKey HER = new ShipKey(5);
    private static final ShipKey HOST = new ShipKey(9);
    private static final ShipKey MATE = new ShipKey(10);
    private static final ShipKey LEADER = new ShipKey(20);
    private static final ShipKey FIRST = new ShipKey(21);
    private static final ShipKey SECOND = new ShipKey(22);
    private static final String LANE = "voidcraft:lane/a-b";
    private static final WorldPoint HERE = new WorldPoint(0, 0, 0);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");

    private static WarpRecord transit(ShipKey ship, long request) {
        return new WarpRecord(ship, State.TRANSIT, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000, 300,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static WarpRecord in(ShipKey ship, long request, State state) {
        return new WarpRecord(ship, state, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000, 300,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static WarpRecord.Bubble bubble(ShipKey host, long hostRequest) {
        return new WarpRecord.Bubble(host, hostRequest, BubbleSlots.Side.BEHIND, 0, 0, 0, 455);
    }

    // ------------------------------------------------------------------------------------------------ the order

    private static WarpChaseRules.OrderFacts facts(State mine) {
        return new WarpChaseRules.OrderFacts(true, false, HER, Optional.of(HOST), true, true, true, false, false,
                mine);
    }

    @Test
    void aShipInWarpPursuesAndOneAtRestIsArmedForTheLaneFirst() {
        assertEquals(new WarpChaseRules.Order(Refusal.NONE, WarpChaseRules.Arm.NONE),
                WarpChaseRules.order(facts(State.TRANSIT)));
        assertEquals(new WarpChaseRules.Order(Refusal.NONE, WarpChaseRules.Arm.INTERCEPT),
                WarpChaseRules.order(facts(State.IDLE)), "a field: by INTERCEPT's route");
        WarpChaseRules.OrderFacts wake = new WarpChaseRules.OrderFacts(true, false, HER, Optional.of(HOST), true,
                false, false, false, false, State.IDLE);
        assertEquals(new WarpChaseRules.Order(Refusal.NONE, WarpChaseRules.Arm.LANE_END),
                WarpChaseRules.order(wake), "a wake: a route to its lane's end; a wake has no lane to read");
        assertEquals(Refusal.COOLDOWN, WarpChaseRules.order(facts(State.COOLDOWN)).refusal());
    }

    @Test
    void anOrderIsRefusedByNameInTheOrderTheRuntimeAlwaysChecked() {
        assertEquals(Refusal.DISABLED, WarpChaseRules.order(new WarpChaseRules.OrderFacts(false, true, HER,
                Optional.empty(), false, true, false, true, true, State.TRANSIT)).refusal());
        assertEquals(Refusal.UNAVAILABLE, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, true, HER,
                Optional.of(HOST), true, true, true, false, false, State.TRANSIT)).refusal());
        assertEquals(Refusal.NO_WARP_READING, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.empty(), false, false, false, false, false, State.TRANSIT)).refusal(), "nothing by it");
        assertEquals(Refusal.NO_WARP_READING, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.of(HER), true, true, true, false, false, State.TRANSIT)).refusal(), "herself");
        assertEquals(Refusal.NO_WARP_READING, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.of(HOST), false, true, true, false, false, State.TRANSIT)).refusal(), "she is at rest");
        assertEquals(Refusal.LANE_NOT_READ, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.of(HOST), true, true, false, false, false, State.TRANSIT)).refusal());
        assertEquals(Refusal.BUSY, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.of(HOST), true, true, true, true, false, State.TRANSIT)).refusal(), "already a guest");
    }

    @Test
    void aShipWhoseMoveIntoABubbleIsHeldOrUnderWayCannotOrderAnotherChase() {
        // Her old join would still be made on its tear, and her new pursuit marked in the bubble she never chased.
        assertEquals(Refusal.TOO_LATE, WarpChaseRules.order(new WarpChaseRules.OrderFacts(true, false, HER,
                Optional.of(MATE), true, true, true, false, true, State.TRANSIT)).refusal());
    }

    // ------------------------------------------------------------------------------------------------- the room

    private static WarpChaseRules.Comer comer(ShipKey ship, BubbleSlots.Side side, double radius,
            WarpChaseRules.Load load) {
        return new WarpChaseRules.Comer(ship, side, radius, load, true, true);
    }

    private static final WarpChaseRules.Load ONE_CREW = new WarpChaseRules.Load(1, 0, 3_000);

    private static WarpChaseRules.Room room(int ships) {
        List<WarpChaseRules.Load> aboard = new ArrayList<>();
        for (int i = 0; i < ships; i++) {
            aboard.add(ONE_CREW);
        }
        return new WarpChaseRules.Room(6, BubbleSlots.Box.of(40), aboard, List.of());
    }

    @Test
    void aBubbleTakesSixShipsCountingItsOwnAndTheSeventhIsRefusedFull() {
        WarpChaseRules.Room room = room(4);
        assertTrue(room.admit(comer(new ShipKey(30), BubbleSlots.Side.BEHIND, 30, ONE_CREW)).refused().isEmpty());
        assertTrue(room.admit(comer(new ShipKey(31), BubbleSlots.Side.ABOVE, 30, ONE_CREW)).refused().isEmpty(),
                "the sixth");
        assertEquals(Optional.of(Refusal.BUBBLE_FULL),
                room.admit(comer(new ShipKey(32), BubbleSlots.Side.BELOW, 30, ONE_CREW)).refused());
    }

    @Test
    void theBlocksOfEveryHullInItAreHeldTo24576() {
        WarpChaseRules.Room room = new WarpChaseRules.Room(6, BubbleSlots.Box.of(40),
                List.of(new WarpChaseRules.Load(1, 0, 20_000)), List.of());
        WarpChaseRules.Load small = new WarpChaseRules.Load(0, 0, 4_576);
        assertTrue(room.admit(comer(new ShipKey(30), BubbleSlots.Side.BEHIND, 20, small)).refused().isEmpty(),
                "24,576 exactly");
        assertEquals(Optional.of(Refusal.BUBBLE_FULL), room.admit(comer(new ShipKey(31), BubbleSlots.Side.BEHIND,
                5, new WarpChaseRules.Load(0, 0, 1))).refused(), "one block more");
        assertEquals(WarpRuntime.CHASE_MAX_BLOCKS, 24_576);
    }

    @Test
    void thePlayersAndThingsOfEveryHullInItAreHeldToTheBubblesCarry() {
        WarpChaseRules.Room room = new WarpChaseRules.Room(6, BubbleSlots.Box.of(40),
                List.of(new WarpChaseRules.Load(30, 60, 100)), List.of());
        assertEquals(Optional.of(Refusal.BUBBLE_FULL), room.admit(comer(new ShipKey(30), BubbleSlots.Side.BEHIND,
                20, new WarpChaseRules.Load(3, 0, 100))).refused(), "33 players");
        assertEquals(Optional.of(Refusal.BUBBLE_FULL), room.admit(comer(new ShipKey(31), BubbleSlots.Side.BEHIND,
                20, new WarpChaseRules.Load(0, 5, 100))).refused(), "65 things");
        assertTrue(room.admit(comer(new ShipKey(32), BubbleSlots.Side.BEHIND, 20,
                new WarpChaseRules.Load(2, 4, 100))).refused().isEmpty(), "32 and 64 are carried");
    }

    @Test
    void chasersOfOneTearAreEachGivenAPlaceOfTheirOwnAndARefusedOneTakesNone() {
        WarpChaseRules.Room room = room(1);
        WarpChaseRules.Admission one = room.admit(comer(new ShipKey(30), BubbleSlots.Side.BEHIND, 30, ONE_CREW));
        WarpChaseRules.Admission refused = room.admit(new WarpChaseRules.Comer(new ShipKey(31),
                BubbleSlots.Side.BEHIND, 30, ONE_CREW, true, false));
        WarpChaseRules.Admission two = room.admit(comer(new ShipKey(32), BubbleSlots.Side.BEHIND, 30, ONE_CREW));
        WarpChaseRules.Admission three = room.admit(comer(new ShipKey(33), BubbleSlots.Side.BEHIND, 30, ONE_CREW));
        assertEquals(Optional.of(Refusal.UNAVAILABLE), refused.refused(), "no frame to place her by");
        assertTrue(refused.slot().isEmpty());
        BubbleSlots.Slot a = one.slot().orElseThrow();
        BubbleSlots.Slot b = two.slot().orElseThrow();
        BubbleSlots.Slot c = three.slot().orElseThrow();
        assertEquals(List.of(0, 1, 2), List.of(a.rank(), b.rank(), c.rank()), "side by side in the row");
        assertTrue(Math.abs(a.right() - b.right()) >= 60 && Math.abs(a.right() - c.right()) >= 60
                && Math.abs(b.right() - c.right()) >= 60, "never one place for two");
        assertEquals(BubbleSlots.place(BubbleSlots.Side.BEHIND, BubbleSlots.Box.of(40),
                List.of(a.placed(30), b.placed(30)), 30), c, "the domain's own placing, given who came before");
    }

    @Test
    void oneWhoseShipsHaveLeftTheirLanesIsRefusedBeforeAnythingIsCounted() {
        WarpChaseRules.Room room = room(6);
        assertEquals(Optional.of(Refusal.NO_WARP_READING), room.admit(new WarpChaseRules.Comer(new ShipKey(30),
                BubbleSlots.Side.BEHIND, 30, ONE_CREW, false, true)).refused(), "not joinable, though full too");
    }

    @Test
    void aHullsBlocksAreCountedOnceAWarpAndAnewTheNext() {
        WarpChaseRules.BlockCounts counts = new WarpChaseRules.BlockCounts();
        AtomicInteger asked = new AtomicInteger();
        assertEquals(9_000, counts.of(HER, 4, 64_000, () -> {
            asked.incrementAndGet();
            return OptionalInt.of(9_000);
        }));
        assertEquals(9_000, counts.of(HER, 4, 64_000, () -> OptionalInt.of(12_000)), "the same warp: kept");
        assertEquals(12_000, counts.of(HER, 5, 64_000, () -> OptionalInt.of(12_000)),
                "her next warp: she was built on since");
        assertEquals(4_096, counts.of(MATE, 1, 4_096, () -> {
            throw new AssertionError("a hull this small is never counted block by block");
        }));
        assertEquals(64_000, counts.of(MATE, 2, 64_000, OptionalInt::empty), "uncounted: her extent");
        counts.forget(HER);
        assertEquals(1, counts.of(HER, 5, 64_000, () -> OptionalInt.of(1)), "forgotten when her warp ended");
        assertEquals(1, asked.get());
    }

    // ------------------------------------------------------------------------------------------------- the tear

    @Test
    void aJoinHeldForItsTearIsMadeOnlyWhileBothAreStillInTheWarpSheCaught() {
        WarpRecord.Bubble his = bubble(HOST, 7);
        assertTrue(WarpChaseRules.stillJoinable(transit(HOST, 7), his, transit(HER, 3), false));
        assertFalse(WarpChaseRules.stillJoinable(transit(HOST, 8), his, transit(HER, 3), false), "his next warp");
        assertFalse(WarpChaseRules.stillJoinable(in(HOST, 7, State.DROPPING_OUT), his,
                transit(HER, 3), false), "he is coming out");
        assertFalse(WarpChaseRules.stillJoinable(transit(HOST, 7), his,
                in(HER, 3, State.DROPPING_OUT), false), "she is");
        assertFalse(WarpChaseRules.stillJoinable(transit(HOST, 7), his, transit(HER, 3), true), "he is observed");
    }

    @Test
    void sheBoardsOnlyWhileHeIsInTransitOnTheWarpSheJoined() {
        WarpRecord.Bubble his = bubble(HOST, 7);
        assertTrue(WarpChaseRules.boardable(transit(HOST, 7), transit(HER, 3), his));
        assertFalse(WarpChaseRules.boardable(transit(HOST, 8), transit(HER, 3), his));
        assertFalse(WarpChaseRules.boardable(transit(HOST, 7), in(HER, 3, State.ARRIVING), his));
    }

    @Test
    void aChunkWaitStartedAtTheNoticeStillWaitsPastTheTearForHerChunks() {
        long tear = 1_000;
        assertEquals(WarpRuntime.MoveGate.CHUNKS, WarpRuntime.moveGate(false, tear - 41, tear));
        assertEquals(WarpRuntime.MoveGate.CHUNKS, WarpRuntime.moveGate(false, tear, tear),
                "on the tear's own tick with her chunks not built, she is not moved anyway");
        assertEquals(WarpRuntime.MoveGate.CHUNKS,
                WarpRuntime.moveGate(false, tear + 10L * WarpRuntime.CHUNK_WAIT_TICKS, tear),
                "she never arrives on ground that is not there, however long it takes");
        assertEquals(WarpRuntime.MoveGate.TEAR, WarpRuntime.moveGate(true, tear - 41, tear), "built: held");
        assertEquals(WarpRuntime.MoveGate.MOVE, WarpRuntime.moveGate(true, tear, tear));
        assertEquals(WarpRuntime.MoveGate.MOVE, WarpRuntime.moveGate(true, 50, 0), "any other move");
    }

    // -------------------------------------------------------------------------------- boarding and formations

    @Test
    void aGuestBoardingALoneHostTimesTheNewGroupByHim() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 100, HER,
                BubbleSlots.Side.BEHIND, new double[] {0, 0, 455}, 40, 20, 300);
        WarpChaseRules.timeByHost(group, HOST, transit(HOST, 7), 1_100);
        assertEquals(OptionalLong.of(1_100), group.endFor(HOST));
        assertEquals(OptionalLong.of(1_100 + WarpGroups.dropBeatTicks(Warp.Kind.NORMAL, 1)), group.endFor(HER));
        assertEquals(7, group.timing().orElseThrow().request());
    }

    /** A formation of three in the lane, her leader setting its end at 2,000 and its timing. */
    private static WarpGroups.Group formation(WarpGroups groups) {
        WarpGroups.Group group = groups.engaged(LEADER, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 100);
        groups.engaged(FIRST, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 100);
        groups.engaged(SECOND, LANE, Warp.Kind.NORMAL, HERE, 40, 20, 100);
        group.went(LEADER, 120);
        group.ends(2_000);
        group.timing(transit(LEADER, 11));
        return group;
    }

    @Test
    void whenHerLeaderBreaksAwayTheFirstFollowerLeadsAndNobodysWarpChanges() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = formation(groups);
        OptionalLong firstEnd = group.endFor(FIRST);
        OptionalLong secondEnd = group.endFor(SECOND);
        // She breaks into another's bubble: boarding it takes her out of her formation, as any leaving does.
        groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 100, LEADER, BubbleSlots.Side.BEHIND,
                new double[] {0, 0, 455}, 40, 20, 900);
        assertEquals(FIRST, group.leader(), "the first of them in formation order");
        assertEquals(List.of(FIRST, SECOND), group.members());
        assertEquals(firstEnd, group.endFor(FIRST), "her own end tick");
        assertEquals(secondEnd, group.endFor(SECOND));
        // A chaser of a follower now breaks into the new leader's bubble, and boarding it moves nobody's end.
        WarpGroups.Group same = groups.boarded(FIRST, LANE, Warp.Kind.NORMAL, 40, 20, 100, HER,
                BubbleSlots.Side.ABOVE, new double[] {0, 455, 20}, 40, 20, 950);
        assertEquals(group, same);
        WarpChaseRules.timeByHost(group, FIRST, transit(FIRST, 12), firstEnd.getAsLong());
        assertEquals(firstEnd, group.endFor(FIRST));
        assertEquals(secondEnd, group.endFor(SECOND), "not moved by her beat");
        assertEquals(11, group.timing().orElseThrow().request(), "its turbulence is timed as it was");
        assertTrue(group.endFor(HER).getAsLong() > 2_000, "the guest drops out on her beat after the group");
    }

    @Test
    void guestsOfALeaderWhoBreaksAwayAreTheNewLeadersAndOneWhoLeadsIsNoGuest() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group group = formation(groups);
        ShipKey guest = new ShipKey(40);
        groups.boarded(LEADER, LANE, Warp.Kind.NORMAL, 40, 20, 100, guest, BubbleSlots.Side.BEHIND,
                new double[] {0, 0, 455}, 40, 20, 400);
        WarpRecord.Bubble ofLeader = new WarpRecord.Bubble(LEADER, 11, BubbleSlots.Side.BEHIND, 0, 0, 0, 455);
        Map<ShipKey, WarpRecord.Bubble> bubbles = Map.of(guest, ofLeader);
        groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 100, LEADER, BubbleSlots.Side.BEHIND,
                new double[] {0, 0, 455}, 40, 20, 900);
        Map<ShipKey, Optional<WarpRecord.Bubble>> rehosted = WarpChaseRules.rehosted(LEADER, groups.of(FIRST),
                ship -> Optional.ofNullable(bubbles.get(ship)), ship -> ship.equals(FIRST) ? 12 : 99);
        assertEquals(Map.of(guest, Optional.of(new WarpRecord.Bubble(FIRST, 12, BubbleSlots.Side.BEHIND, 0, 0, 0,
                455))), rehosted, "her place unchanged, under the first follower");

        // A host with guests alone: the first guest leads the rest and is no guest herself.
        WarpGroups alone = new WarpGroups();
        ShipKey other = new ShipKey(41);
        alone.boarded(LEADER, LANE, Warp.Kind.NORMAL, 40, 20, 100, guest, BubbleSlots.Side.BEHIND,
                new double[] {0, 0, 455}, 40, 20, 400);
        alone.boarded(LEADER, LANE, Warp.Kind.NORMAL, 40, 20, 100, other, BubbleSlots.Side.ABOVE,
                new double[] {0, 455, 20}, 40, 20, 410);
        alone.left(LEADER);
        Map<ShipKey, WarpRecord.Bubble> theirs = Map.of(guest, ofLeader, other,
                new WarpRecord.Bubble(LEADER, 11, BubbleSlots.Side.ABOVE, 0, 0, 455, 20));
        Map<ShipKey, Optional<WarpRecord.Bubble>> led = WarpChaseRules.rehosted(LEADER, alone.of(guest),
                ship -> Optional.ofNullable(theirs.get(ship)), ship -> 30);
        assertEquals(Optional.empty(), led.get(guest));
        assertEquals(Optional.of(new WarpRecord.Bubble(guest, 30, BubbleSlots.Side.ABOVE, 0, 0, 455, 20)),
                led.get(other));
        assertTrue(WarpChaseRules.rehosted(LEADER, Optional.empty(), ship -> Optional.empty(), ship -> 1).isEmpty(),
                "nobody left behind her");
    }

    @Test
    void aWholeFormationBreakingInOnOneTickEachComesInAtHerOwnPlace() {
        WarpGroups groups = new WarpGroups();
        WarpGroups.Group formation = formation(groups);
        WarpChaseRules.Room room = new WarpChaseRules.Room(6, BubbleSlots.Box.of(40), List.of(ONE_CREW), List.of());
        List<BubbleSlots.Slot> slots = new ArrayList<>();
        for (ShipKey chaser : List.of(LEADER, FIRST, SECOND)) {
            slots.add(room.admit(comer(chaser, BubbleSlots.Side.BEHIND, 20, ONE_CREW)).slot().orElseThrow());
        }
        WarpGroups.Group bubble = null;
        for (int i = 0; i < 3; i++) {
            ShipKey chaser = List.of(LEADER, FIRST, SECOND).get(i);
            BubbleSlots.Slot slot = slots.get(i);
            bubble = groups.boarded(HOST, LANE, Warp.Kind.NORMAL, 40, 20, 100, chaser, BubbleSlots.Side.BEHIND,
                    new double[] {slot.right(), slot.up(), slot.back()}, 40, 20, 900);
            WarpChaseRules.timeByHost(bubble, HOST, transit(HOST, 7), 1_500);
        }
        assertEquals(List.of(), formation.members(), "the formation is empty and gone");
        assertTrue(groups.all().stream().noneMatch(g -> g == formation));
        assertEquals(List.of(HOST, LEADER, FIRST, SECOND), bubble.members());
        assertEquals(List.of(1, 2, 3), List.of(bubble.place(LEADER), bubble.place(FIRST), bubble.place(SECOND)));
        assertNotEquals(bubble.offsetOf(LEADER, 1)[0], bubble.offsetOf(FIRST, 1)[0]);
        assertEquals(OptionalLong.of(1_500 + WarpGroups.dropBeatTicks(Warp.Kind.NORMAL, 3)), bubble.endFor(SECOND));
    }

    // -------------------------------------------------------------------------------------------------- the cues

    @Test
    void eachStageGoesToEveryChaserOfHerTearTheHostAndEveryOtherShipAlreadyInHisBubble() {
        Map<Warp.BreachRole, List<ShipKey>> crews = WarpChaseRules.breachCrews(List.of(HER, FIRST), HOST,
                List.of(HOST, MATE, HER, LEADER));
        assertEquals(List.of(HER, FIRST), crews.get(Warp.BreachRole.CHASER), "she and the one beside her");
        assertEquals(List.of(HOST), crews.get(Warp.BreachRole.HOST));
        assertEquals(List.of(MATE, LEADER), crews.get(Warp.BreachRole.MATE), "in place order, never a chaser or him");
        assertEquals(List.of(), WarpChaseRules.breachCrews(List.of(HER), HOST, List.of()).get(Warp.BreachRole.MATE),
                "he flies alone");
    }

    @Test
    void onlyTheTearRaisesRedAlertAndOnlyAboardTheShipWhoseBubbleItIs() {
        assertEquals(List.of(HOST), WarpChaseRules.alarmed(Warp.BreachStage.TEAR, HER, HOST, false),
                "her own crew know she is breaking in: the alarm is for those she breaks in on");
        assertEquals(List.of(), WarpChaseRules.alarmed(Warp.BreachStage.TEAR, HER, HOST, true),
                "the alarm would give her away");
        for (Warp.BreachStage stage : List.of(Warp.BreachStage.CLOSING, Warp.BreachStage.BREAKING_IN,
                Warp.BreachStage.JOINED, Warp.BreachStage.FAILED)) {
            assertEquals(List.of(), WarpChaseRules.alarmed(stage, HER, HOST, false),
                    stage.name() + ": the wall is not breached yet, or was long ago");
        }
    }

    @Test
    void anEndingGoesToEveryoneItWasToldToEachAsTheyWereToldIt() {
        WarpChases.Pursuit pursuit = new WarpChases.Pursuit(HER, MATE, 3, BubbleSlots.Side.BELOW, 0,
                Warp.ChaseJoin.PURSUING, Optional.empty(), 0, Refusal.NONE);
        WarpChases.Tear tear = new WarpChases.Tear(HOST, 1_000, Warp.Kind.NORMAL, List.of(FIRST, HER),
                Map.of(FIRST, new WarpChases.Seat(0, 0, 2, 96), HER, new WarpChases.Seat(2, 1, 2, 96)));
        assertEquals(Map.of(Warp.BreachRole.HOST, List.of(MATE)), WarpChaseRules.endingCrews(
                new WarpChases.Ended(pursuit, WarpChases.Tell.CLOSING_CALLED_OFF, Optional.empty(), Set.of(MATE)),
                MATE), "she was told by her own scanner, and nobody else was told");
        Map<Warp.BreachRole, List<ShipKey>> away = WarpChaseRules.endingCrews(new WarpChases.Ended(pursuit,
                WarpChases.Tell.GOT_AWAY, Optional.of(tear), Set.of(HER, FIRST, HOST, MATE)), HOST);
        assertEquals(List.of(HER, FIRST).stream().sorted(java.util.Comparator.comparingLong(ShipKey::value))
                .toList(), away.get(Warp.BreachRole.CHASER), "every chaser of her tear as the chaser");
        assertEquals(List.of(HOST), away.get(Warp.BreachRole.HOST));
        assertEquals(List.of(MATE), away.get(Warp.BreachRole.MATE));
        assertFalse(WarpChaseRules.endingCrews(new WarpChases.Ended(pursuit, WarpChases.Tell.BREAK_IN_FAILED,
                Optional.of(tear), Set.of(HER)), HOST).containsKey(Warp.BreachRole.HOST),
                "red if a crew never told were told it failed");
    }

    /**
     * The owner flew {@code chase 5} (2026-12-29) and every chaser went in the Kestrel's group: a group warp, not a
     * chase. A chaser goes in no group at all, by any path that makes one (an ENGAGE beside others, the foreseen group
     * at ARM, a resume, which arms and engages again): she flies her own bubble, as in the Movie ("every ship is in her
     * own bubble"), until she tears into her quarry's. A pursuit that failed still keeps her apart for the rest of that
     * warp. After a restart, which forgets every pursuit, two ships both restored in the middle of a warp are kept
     * apart until their warps are over, so a chaser and her quarry restored charging do not go as one.
     */
    @Test
    void aChaserGoesInNoGroupByAnyPath() {
        java.util.function.Function<ShipKey, Optional<ShipKey>> pursues = ship -> ship.equals(FIRST)
                || ship.equals(SECOND) ? Optional.of(HOST) : Optional.empty();
        java.util.function.Predicate<ShipKey> none = ship -> false;
        assertTrue(WarpChaseRules.apart(FIRST, HOST, pursues, none), "she chases him");
        assertTrue(WarpChaseRules.apart(HOST, FIRST, pursues, none), "he is chased by her");
        assertTrue(WarpChaseRules.apart(FIRST, MATE, pursues, none), "nor with a ship already in warp beside him");
        assertTrue(WarpChaseRules.apart(MATE, SECOND, pursues, none), "whoever engages beside her");
        assertTrue(WarpChaseRules.apart(FIRST, SECOND, pursues, none), "two chasers each fly their own bubble");
        assertFalse(WarpChaseRules.apart(HOST, MATE, pursues, none), "a group warp is still a group warp");
        assertFalse(WarpChaseRules.apart(FIRST, FIRST, pursues, none), "nobody is apart from herself");

        java.util.function.Predicate<ShipKey> restored = Set.of(HER, HOST)::contains;
        java.util.function.Function<ShipKey, Optional<ShipKey>> forgotten = ship -> Optional.empty();
        assertTrue(WarpChaseRules.apart(HER, HOST, forgotten, restored), "both restored mid-warp: kept apart");
        assertFalse(WarpChaseRules.apart(HER, MATE, forgotten, restored), "one armed after the restart may join");
    }

    /**
     * Seen live (2026-12-29): a chaser who rode the Kestrel's bubble to Alpha Centauri still held her pursuit there,
     * IN_BUBBLE, and the Kestrel was still chased by her. A pursuit is her drive's, from the ARM SLIPSTREAM gave her to
     * the end of that warp, however it ends.
     */
    @Test
    void aPursuitEndsWhenHerDriveGoesBackToRest() {
        assertTrue(WarpChaseRules.warpOver(Optional.of(State.ARRIVING), State.COOLDOWN), "she arrived");
        assertTrue(WarpChaseRules.warpOver(Optional.of(State.TRANSIT), State.IDLE), "placed and idle");
        assertTrue(WarpChaseRules.warpOver(Optional.of(State.READY), State.COOLDOWN), "her arm was aborted");
        assertFalse(WarpChaseRules.warpOver(Optional.of(State.IDLE), State.VALIDATING), "SLIPSTREAM armed her");
        assertFalse(WarpChaseRules.warpOver(Optional.of(State.ENGAGING), State.TRANSIT));
        assertFalse(WarpChaseRules.warpOver(Optional.of(State.COOLDOWN), State.IDLE), "she was at rest already");
        assertFalse(WarpChaseRules.warpOver(Optional.empty(), State.IDLE));
    }

    /**
     * A live test of 2026-12-30: the Endeavour's every solve said CATCH_TOO_LATE, she overtook the Kestrel and
     * came out of warp first, and her pursuit went with her warp untold. A pursuit outrun when her warp (or the
     * Kestrel's) ends is told so, by its last solve's reason; one never solved, or solved catchable, or not outrun, is
     * not.
     */
    @Test
    void aPursuitOutrunWhenItsWarpEndsIsToldByItsLastSolve() {
        for (Refusal why : List.of(Refusal.CATCH_TOO_LATE, Refusal.SHE_IS_FASTER, Refusal.NOT_FASTER)) {
            assertEquals(Optional.of(why), WarpChaseRules.outrunAtEnd(pursuit(Warp.ChaseJoin.PURSUING,
                    Optional.of(new dev.voidcraft.domain.warp.SlipstreamSolve.Catch(false, 0, 0, why)))));
        }
        assertEquals(Optional.empty(), WarpChaseRules.outrunAtEnd(pursuit(Warp.ChaseJoin.PURSUING,
                Optional.empty())), "never solved");
        assertEquals(Optional.empty(), WarpChaseRules.outrunAtEnd(pursuit(Warp.ChaseJoin.PURSUING, Optional.of(
                new dev.voidcraft.domain.warp.SlipstreamSolve.Catch(true, 40, 300, Refusal.NONE)))), "catchable");
        assertEquals(Optional.empty(), WarpChaseRules.outrunAtEnd(pursuit(Warp.ChaseJoin.PURSUING, Optional.of(
                new dev.voidcraft.domain.warp.SlipstreamSolve.Catch(false, 0, 0, Refusal.AHEAD_OF_HER)))),
                "ahead of her is caught, not outrun");
        assertEquals(Optional.empty(), WarpChaseRules.outrunAtEnd(pursuit(Warp.ChaseJoin.IN_BUBBLE, Optional.of(
                new dev.voidcraft.domain.warp.SlipstreamSolve.Catch(false, 0, 0, Refusal.CATCH_TOO_LATE)))),
                "in her bubble");
    }

    private static WarpChases.Pursuit pursuit(Warp.ChaseJoin join,
            Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Catch> solved) {
        return new WarpChases.Pursuit(HER, HOST, 3, BubbleSlots.Side.BEHIND, 0, join, solved, 0, Refusal.NONE);
    }
}
