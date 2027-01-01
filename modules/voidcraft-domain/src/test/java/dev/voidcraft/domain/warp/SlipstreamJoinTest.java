package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpRecovery.Action;
import dev.voidcraft.domain.warp.WarpRecovery.Seen;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Optional;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/** ADR-0187 C4: the journal of a join, and where a hull is seen against it after a crash. */
class SlipstreamJoinTest {

    private static final ShipKey GUEST = new ShipKey(12);
    private static final ShipKey HOST = new ShipKey(9);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");
    private static final IntFunction<WorldPoint> SLOTS = slot -> new WorldPoint(5_600_000.5 + slot * 20_000.0,
            128.5, 5_600_000.5);
    private static final WarpRecord.Bubble BUBBLE = new WarpRecord.Bubble(HOST, 7, BubbleSlots.Side.BEHIND, 0, 0, 0,
            455);
    /** Her place in the host's slot 1: 455 m behind him. */
    private static final WorldPoint PLACE = new WorldPoint(5_620_000.5, 128.5, 5_599_545.5);

    private static WarpRecord inTransit() {
        return new WarpRecord(GUEST, State.TRANSIT, 4, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000, 300,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static WarpJournal inHerOwnSlot() {
        return new WarpJournal(GUEST, 4, WarpJournal.Stage.IN_CORRIDOR, 3, Optional.of(SLOTS.apply(3)), 2);
    }

    @Test
    void theIntentNamesHerOwnSlotThePlaceAndTheBubbleAndCountsAMove() {
        WarpJournal intent = SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE);
        assertEquals(WarpJournal.Stage.JOIN_INTENT, intent.stage());
        assertEquals(3, intent.slot());
        assertEquals(Optional.of(PLACE), intent.target());
        assertEquals(Optional.of(BUBBLE), intent.joining());
        assertEquals(3, intent.moveGeneration(), "a crew member logged out before it is put back aboard after it");
    }

    @Test
    void onlyAShipInHerOwnSlotJoins() {
        WarpJournal placing = new WarpJournal(GUEST, 4, WarpJournal.Stage.PLACE_INTENT, -1,
                Optional.of(SLOTS.apply(3)), 2);
        assertThrows(IllegalStateException.class, () -> SlipstreamJoin.intent(placing, BUBBLE, PLACE));
    }

    @Test
    void joinedSheIsInTheHostsSlotAtHerPlace() {
        WarpJournal joined = SlipstreamJoin.joined(SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE), 1);
        assertEquals(WarpJournal.Stage.IN_CORRIDOR, joined.stage());
        assertEquals(1, joined.slot());
        assertEquals(Optional.of(PLACE), joined.target());
        assertEquals(Optional.empty(), joined.joining());
        assertEquals(3, joined.moveGeneration(), "the settle is not another move");
    }

    @Test
    void notJoinedSheIsBackInHerOwnSlot() {
        WarpJournal stayed = SlipstreamJoin.stayed(SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE),
                SLOTS.apply(3));
        assertEquals(WarpJournal.Stage.IN_CORRIDOR, stayed.stage());
        assertEquals(3, stayed.slot());
        assertEquals(Optional.of(SLOTS.apply(3)), stayed.target());
        assertEquals(Optional.empty(), stayed.joining());
        assertEquals(inHerOwnSlot().moveGeneration(), stayed.moveGeneration());
    }

    @Test
    void boardedSheIsWhereHerHostIsAndEndsOnHisBeat() {
        WarpRecord boarded = SlipstreamJoin.boarded(inTransit(), BUBBLE, 640, 2_000, 700);
        assertEquals(Optional.of(BUBBLE), boarded.bubble());
        assertEquals(640, boarded.reachedPermille());
        assertEquals(640, boarded.leg().orElseThrow().startPermille());
        assertEquals(700, boarded.transitStartTick());
        assertEquals(1_300, boarded.transitTicks());
        assertEquals(640, WarpMachine.reachedAt(boarded, 700), "she is at his place on the tick she boards");
        assertEquals(1000, WarpMachine.reachedAt(boarded, 2_000), "and comes out when he does");
    }

    @Test
    void aGuestWhoNowLeadsTheRestIsNoGuestAndKeepsHerWarp() {
        WarpRecord boarded = SlipstreamJoin.boarded(inTransit(), BUBBLE, 640, 2_000, 700);
        WarpRecord leads = SlipstreamJoin.unboarded(boarded);
        assertEquals(Optional.empty(), leads.bubble());
        assertEquals(boarded, SlipstreamJoin.adopted(leads, BUBBLE), "nothing else of her drive is changed");
    }

    @Test
    void onlyAShipInTransitBoards() {
        WarpRecord engaging = inTransit().edit().to(State.ENGAGING, 5).build();
        assertThrows(IllegalStateException.class, () -> SlipstreamJoin.boarded(engaging, BUBBLE, 640, 2_000, 700));
    }

    @Test
    void aJoinIntentIsSeenAtItsTargetOrInHerOwnSlot() {
        WarpJournal intent = SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE);
        assertEquals(Seen.AT_TARGET, WarpRecovery.seen(intent, PLACE, SLOTS, 2_000));
        assertEquals(Seen.AT_TARGET, WarpRecovery.seen(intent, new WorldPoint(PLACE.x() + 30, PLACE.y(), PLACE.z()),
                SLOTS, 2_000));
        assertEquals(Seen.IN_SLOT, WarpRecovery.seen(intent, SLOTS.apply(3), SLOTS, 2_000));
        assertEquals(Seen.ELSEWHERE, WarpRecovery.seen(intent, new WorldPoint(0, 64, 0), SLOTS, 2_000));
    }

    @Test
    void theOtherStagesAreSeenAsBefore() {
        WarpJournal placing = new WarpJournal(GUEST, 4, WarpJournal.Stage.PLACE_INTENT, 3,
                Optional.of(new WorldPoint(100, 64, 100)), 2);
        assertEquals(Seen.AT_TARGET, WarpRecovery.seen(placing, new WorldPoint(100, 64, 100), SLOTS, 2_000));
        assertEquals(Seen.IN_SLOT, WarpRecovery.seen(placing, SLOTS.apply(3), SLOTS, 2_000));
        WarpJournal corridor = new WarpJournal(GUEST, 4, WarpJournal.Stage.CORRIDOR_INTENT, 3,
                Optional.of(SLOTS.apply(3)), 2);
        assertEquals(Seen.IN_SLOT, WarpRecovery.seen(corridor, SLOTS.apply(3), SLOTS, 2_000));
        assertEquals(Seen.ELSEWHERE, WarpRecovery.seen(corridor, new WorldPoint(0, 64, 0), SLOTS, 2_000));
        WarpJournal none = WarpJournal.none(GUEST);
        assertEquals(Seen.ELSEWHERE, WarpRecovery.seen(none, SLOTS.apply(3), SLOTS, 2_000));
    }

    @Test
    void recoveryFinishesAJoinWithoutMovingHer() {
        WarpJournal intent = SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE);
        SlipstreamJoin.Recovered joined = SlipstreamJoin.recover(inTransit(), intent, Action.JOINED, SLOTS, 1)
                .orElseThrow();
        assertEquals(Optional.of(BUBBLE), joined.record().bubble());
        assertEquals(1, joined.journal().slot());
        assertEquals(WarpJournal.Stage.IN_CORRIDOR, joined.journal().stage());
        SlipstreamJoin.Recovered stayed = SlipstreamJoin.recover(inTransit(), intent, Action.RESUME_TRANSIT, SLOTS, 1)
                .orElseThrow();
        assertEquals(Optional.empty(), stayed.record().bubble());
        assertEquals(3, stayed.journal().slot());
        assertEquals(inHerOwnSlot().moveGeneration(), stayed.journal().moveGeneration());
        assertTrue(SlipstreamJoin.recover(inTransit(), intent, Action.SETTLE_WHERE_SHE_IS, SLOTS, 1).isEmpty(),
                "every other ending is the drive's ordinary one");
        assertTrue(SlipstreamJoin.recover(inTransit(), inHerOwnSlot(), Action.RESUME_TRANSIT, SLOTS, 1).isEmpty(),
                "and a journal with no join is not this one's");
    }

    // ADR-0187 C5: how a guest's ride ends, decided from her host's record by the one rule used live and after a boot

    private static final WarpMachine MACHINE = new WarpMachine(WarpTuning.standard());

    private static WarpRecord guest() {
        return SlipstreamJoin.adopted(inTransit(), BUBBLE);
    }

    private static WarpRecord host(State state, long request, int reached) {
        WarpRecord.Builder b = new WarpRecord(HOST, State.TRANSIT, request, 10, Optional.of(LEG), 0, 100, 100, 0,
                true, 100, 1000, reached, DropCause.NONE, Refusal.NONE, 0, Optional.empty()).edit();
        if (state != State.TRANSIT) {
            b.to(state, 500);
            b.reached = reached;
        }
        return b.build();
    }

    @Test
    void whileHeRidesOnSheRidesOnAndNothingIsMoved() {
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, guest(),
                Optional.of(host(State.TRANSIT, 7, 400)), 500));
    }

    @Test
    void heDropsOutAndSheDropsOutWhereHeDidOnTheSameTick() {
        WarpMachine.Step step = SlipstreamJoin.ending(MACHINE, guest(),
                Optional.of(host(State.DROPPING_OUT, 7, 470)), 500).orElseThrow();
        assertEquals(State.DROPPING_OUT, step.record().state());
        assertEquals(DropCause.HOST_DROPPED, step.record().dropCause());
        assertEquals(470, step.record().reachedPermille());
        assertTrue(step.effects().contains(new WarpEffect.MoveToLanePoint(4, 470, false, DropCause.HOST_DROPPED)));
    }

    @Test
    void heIsGoneHeldOrOnAnotherWarpAndSheDropsOutWhereSheIs() {
        int here = WarpMachine.reachedAt(guest(), 500);
        for (Optional<WarpRecord> his : java.util.List.of(Optional.<WarpRecord>empty(),
                Optional.of(host(State.QUARANTINED, 7, 470)), Optional.of(host(State.TRANSIT, 8, 100)))) {
            WarpMachine.Step step = SlipstreamJoin.ending(MACHINE, guest(), his, 500).orElseThrow();
            assertEquals(State.DROPPING_OUT, step.record().state(), his.toString());
            assertEquals(here, step.record().reachedPermille(), his.toString());
        }
    }

    @Test
    void heArrivesOrIsBeingObservedAndHerOwnTransitIsLeftToEndOnHerBeat() {
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, guest(),
                Optional.of(host(State.ARRIVING, 7, 1000)), 500));
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, guest(),
                Optional.of(host(State.RECOVERING, 7, 470)), 500));
    }

    @Test
    void aShipThatIsNoGuestOrNoLongerInTransitHasNoEndingHere() {
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, inTransit(),
                Optional.of(host(State.DROPPING_OUT, 7, 470)), 500));
        WarpRecord leaving = MACHINE.hostDropped(guest(), 470, 500).record();
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, leaving,
                Optional.of(host(State.DROPPING_OUT, 7, 470)), 501), "dropped once only");
    }

    // ------------------------------------------------------------------- the master plan's section 9, step 5

    /** Past the bubble's edge she drops out alone, where she is on the lane, and is nobody's guest from then on. */
    @Test
    void aGuestWhoFliesPastTheEdgeDropsOutAloneWhereSheIs() {
        int here = WarpMachine.reachedAt(guest(), 500);
        WarpMachine.Step step = MACHINE.leftBubble(guest(), 500);
        assertEquals(State.DROPPING_OUT, step.record().state());
        assertEquals(DropCause.LEFT_BUBBLE, step.record().dropCause());
        assertEquals(here, step.record().reachedPermille(), "at her own point of the lane");
        assertEquals(Optional.empty(), step.record().bubble(), "she left it");
        assertTrue(step.effects().contains(new WarpEffect.MoveToLanePoint(4, here, false, DropCause.LEFT_BUBBLE)),
                step.effects().toString());
        assertEquals(Optional.empty(), SlipstreamJoin.ending(MACHINE, step.record(),
                Optional.of(host(State.DROPPING_OUT, 7, 470)), 501), "his ending is not hers any more");
        assertEquals(step.record(), MACHINE.leftBubble(step.record(), 501).record(), "dropped once only");
    }

    /**
     * The guard that checks ships are where the corridor thinks they are: a joined guest is seen in her slot anywhere
     * out to the bubble's edge, 1,500 m from his middle, on any side of her berth, and a real loss is still caught.
     */
    @Test
    void aFlyingGuestIsSeenInHerSlotOutToTheEdgeAndLostBeyondIt() {
        WarpJournal joined = SlipstreamJoin.joined(SlipstreamJoin.intent(inHerOwnSlot(), BUBBLE, PLACE), 1);
        WorldPoint his = SLOTS.apply(1);
        // 1,500 m from his middle, straight away from her berth: 1,955 m from it.
        WorldPoint far = new WorldPoint(his.x(), his.y(), his.z() + 1_500);
        assertEquals(Seen.IN_SLOT, WarpRecovery.seen(joined, far, SLOTS, 2_000));
        WorldPoint side = new WorldPoint(his.x() + 1_060, his.y() + 1_060, his.z());
        assertEquals(Seen.IN_SLOT, WarpRecovery.seen(joined, side, SLOTS, 2_000));
        WorldPoint lost = new WorldPoint(his.x(), his.y(), his.z() + 2_100);
        assertEquals(Seen.ELSEWHERE, WarpRecovery.seen(joined, lost, SLOTS, 2_000),
                "2,100 m from his slot and 2,555 m from her berth: not where the corridor thinks she is");
        assertEquals(Seen.ELSEWHERE, WarpRecovery.seen(joined, SLOTS.apply(3), SLOTS, 2_000),
                "back in her own old slot is a real loss too");
    }
}
