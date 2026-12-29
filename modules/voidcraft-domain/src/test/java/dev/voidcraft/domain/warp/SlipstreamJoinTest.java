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
        assertTrue(SlipstreamJoin.recover(inTransit(), intent, Action.SETTLE_WHERE_SHE_IS, SLOTS, 1).isEmpty(),
                "every other ending is the drive's ordinary one");
        assertTrue(SlipstreamJoin.recover(inTransit(), inHerOwnSlot(), Action.RESUME_TRANSIT, SLOTS, 1).isEmpty(),
                "and a journal with no join is not this one's");
    }
}
