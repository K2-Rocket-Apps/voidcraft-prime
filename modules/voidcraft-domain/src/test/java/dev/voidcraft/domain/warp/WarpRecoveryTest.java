package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D5: what a restart does at every journal stage, from where the engine holds the hull. */
class WarpRecoveryTest {

    private static final ShipKey SHIP = new ShipKey(4);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");

    private static WarpRecord in(State state) {
        return new WarpRecord(SHIP, state, 1, 10, Optional.of(LEG), 0, 100, 100, 0, true, 10, 400, 300,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static Optional<WarpJournal> at(WarpJournal.Stage stage) {
        Optional<WorldPoint> target = stage == WarpJournal.Stage.NONE ? Optional.empty()
                : Optional.of(new WorldPoint(1, 2, 3));
        int slot = stage == WarpJournal.Stage.PLACE_INTENT || stage == WarpJournal.Stage.NONE ? -1 : 3;
        return Optional.of(new WarpJournal(SHIP, 1, stage, slot, target, 2));
    }

    private static Action decide(State state, WarpJournal.Stage stage, Seen seen) {
        return WarpRecovery.decide(in(state), at(stage), seen).action();
    }

    @Test
    void anIdleDriveHasNothingToRecover() {
        assertEquals(Action.NOTHING, WarpRecovery.decide(WarpRecord.idle(SHIP), Optional.empty(), Seen.UNKNOWN)
                .action());
    }

    @Test
    void anUnobservedHullIsWaitedForAndAMissingOneIsQuarantined() {
        assertEquals(Action.WAIT, decide(State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR, Seen.UNKNOWN));
        assertEquals(Action.QUARANTINE, decide(State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR, Seen.GONE));
    }

    @Test
    void aCorridorIntentIsResolvedByWhereSheIs() {
        assertEquals(Action.RESUME_TRANSIT, decide(State.ENGAGING, WarpJournal.Stage.CORRIDOR_INTENT, Seen.IN_SLOT));
        assertEquals(Action.CANCEL_ENGAGE, decide(State.ENGAGING, WarpJournal.Stage.CORRIDOR_INTENT,
                Seen.ELSEWHERE));
    }

    @Test
    void aTransitInTheCorridorContinuesAndOneFoundOutsideEndsWhereSheIs() {
        assertEquals(Action.RESUME_TRANSIT, decide(State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR, Seen.IN_SLOT));
        assertEquals(Action.SETTLE_WHERE_SHE_IS, decide(State.TRANSIT, WarpJournal.Stage.IN_CORRIDOR,
                Seen.ELSEWHERE));
        assertEquals(Action.PLACE_AGAIN, decide(State.DROPPING_OUT, WarpJournal.Stage.IN_CORRIDOR, Seen.IN_SLOT),
                "an abort pressed before the crash is not lost");
    }

    @Test
    void aPlacementIntentIsCompletedOrMadeNowButNeverTwice() {
        assertEquals(Action.COMPLETE, decide(State.ARRIVING, WarpJournal.Stage.PLACE_INTENT, Seen.AT_TARGET));
        assertEquals(Action.PLACE_AGAIN, decide(State.ARRIVING, WarpJournal.Stage.PLACE_INTENT, Seen.IN_SLOT));
        assertEquals(Action.SETTLE_WHERE_SHE_IS, decide(State.DROPPING_OUT, WarpJournal.Stage.PLACE_INTENT,
                Seen.ELSEWHERE));
    }

    @Test
    void aSpinUpWithNoMoveJournalledVentsAndAnythingElseUnjournalledIsQuarantined() {
        assertEquals(Action.CANCEL_ENGAGE, decide(State.ENGAGING, WarpJournal.Stage.NONE, Seen.ELSEWHERE));
        assertEquals(Action.QUARANTINE, decide(State.TRANSIT, WarpJournal.Stage.NONE, Seen.ELSEWHERE));
    }

    // ------------------------------------------------------------------------------------------ ADR-0187: guests

    private static final ShipKey HOST = new ShipKey(9);
    private static final WarpRecord.Bubble BUBBLE = new WarpRecord.Bubble(HOST, 7, BubbleSlots.Side.BEHIND, 0, 0, 0,
            455);

    private static WarpRecord guest(State state) {
        WarpRecord.Builder b = in(state).edit();
        b.bubble = Optional.of(BUBBLE);
        return b.build();
    }

    private static Optional<WarpJournal> joining() {
        return Optional.of(new WarpJournal(SHIP, 1, WarpJournal.Stage.JOIN_INTENT, 3,
                Optional.of(new WorldPoint(5_600_000.5, 128.5, 5_620_455.5)), 3, Optional.of(BUBBLE)));
    }

    private static WarpRecord host(State state, long request, int reached) {
        return new WarpRecord(HOST, state, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 10, 400, reached,
                state == State.DROPPING_OUT || state == State.COOLDOWN && reached < 1000 ? DropCause.ABORTED
                        : DropCause.NONE, Refusal.NONE, 0,
                Optional.empty());
    }

    /** The join's move never happened: she is still in her own slot, on her own transit, and the chase goes on. */
    @Test
    void joinIntentSeenInOwnSlotStaysInOwnTransit() {
        WarpRecovery.Decision decision = WarpRecovery.decide(in(State.TRANSIT), joining(), Seen.IN_SLOT);
        assertEquals(Action.RESUME_TRANSIT, decision.action());
        assertEquals(DropCause.NONE, decision.cause());
    }

    /** The join's move happened: she is at her place in the host's bubble, and is his guest from now on. */
    @Test
    void joinIntentSeenAtHostOffsetIsInBubble() {
        WarpRecovery.Decision decision = WarpRecovery.decide(in(State.TRANSIT), joining(), Seen.AT_TARGET);
        assertEquals(Action.JOINED, decision.action());
        assertEquals(DropCause.NONE, decision.cause());
    }

    @Test
    void joinIntentSeenElsewhereEndsWhereSheIs() {
        assertEquals(Action.SETTLE_WHERE_SHE_IS, WarpRecovery.decide(in(State.TRANSIT), joining(), Seen.ELSEWHERE)
                .action());
        assertEquals(Action.WAIT, WarpRecovery.decide(in(State.TRANSIT), joining(), Seen.UNKNOWN).action());
        assertEquals(Action.QUARANTINE, WarpRecovery.decide(in(State.TRANSIT), joining(), Seen.GONE).action());
    }

    /** A move whose intent was durable is never entered again blindly: no answer to a join is to make it again. */
    @Test
    void nothingIsMovedTwice() {
        for (Seen seen : Seen.values()) {
            Action action = WarpRecovery.decide(in(State.TRANSIT), joining(), seen).action();
            assertTrue(action != Action.PLACE_AGAIN && action != Action.COMPLETE && action != Action.CANCEL_ENGAGE,
                    seen + ": " + action);
        }
        // A guest in the host's bubble is in his slot, as any of his group is: her transit continues there.
        assertEquals(Action.RESUME_TRANSIT, WarpRecovery.decide(guest(State.TRANSIT),
                at(WarpJournal.Stage.IN_CORRIDOR), Seen.IN_SLOT).action());
        for (WarpRecovery.Fate fate : WarpRecovery.Fate.values()) {
            assertFalse(fate.name().isEmpty(), "every fate is one move for her at most, and none for anyone else");
        }
    }

    @Test
    void guestStaysWhileHerHostIsInTransit() {
        WarpRecovery.GuestFate fate = WarpRecovery.guest(BUBBLE, Optional.of(host(State.TRANSIT, 7, 600)), 600);
        assertEquals(WarpRecovery.Fate.STAY, fate.fate());
    }

    /** Her host is gone from the save or the engine: she drops out where she is, his last place by her re-basing. */
    @Test
    void guestWhoseHostIsGoneDropsOutAtHerOwnPlace() {
        WarpRecovery.GuestFate fate = WarpRecovery.guest(BUBBLE, Optional.empty(), 640);
        assertEquals(WarpRecovery.Fate.DROP_OUT, fate.fate());
        assertEquals(640, fate.permille());
        assertFalse(fate.reason().isEmpty());
    }

    @Test
    void guestWhoseHostDroppedOutDropsOutAtHostsReachedPermille() {
        WarpRecovery.GuestFate dropping = WarpRecovery.guest(BUBBLE, Optional.of(host(State.DROPPING_OUT, 7, 580)),
                640);
        assertEquals(WarpRecovery.Fate.DROP_OUT, dropping.fate());
        assertEquals(580, dropping.permille(), "where he dropped, not where her clock says");
        WarpRecovery.GuestFate dropped = WarpRecovery.guest(BUBBLE, Optional.of(host(State.COOLDOWN, 7, 580)), 640);
        assertEquals(WarpRecovery.Fate.DROP_OUT, dropped.fate());
        assertEquals(580, dropped.permille());
    }

    @Test
    void guestWhoseHostIsQuarantinedDropsOut() {
        WarpRecovery.GuestFate fate = WarpRecovery.guest(BUBBLE, Optional.of(host(State.QUARANTINED, 7, 500)), 610);
        assertEquals(WarpRecovery.Fate.DROP_OUT, fate.fate());
        assertEquals(610, fate.permille(), "she is never held for an operator because he is");
    }

    /** Both are recovered from one save: while his place is still being observed, she waits for it. */
    @Test
    void guestWaitsForAHostStillBeingRecovered() {
        assertEquals(WarpRecovery.Fate.WAIT, WarpRecovery.guest(BUBBLE, Optional.of(host(State.RECOVERING, 7, 500)),
                610).fate());
    }

    /** He was placed at his arrival before the crash and she was not: she comes out at her place beside his. */
    @Test
    void hostPlacedGuestStillInCorridorIsPlacedAtOffset() {
        WarpRecovery.GuestFate arriving = WarpRecovery.guest(BUBBLE, Optional.of(host(State.ARRIVING, 7, 1000)), 990);
        assertEquals(WarpRecovery.Fate.ARRIVE, arriving.fate());
        assertEquals(1000, arriving.permille());
        WarpRecovery.GuestFate arrived = WarpRecovery.guest(BUBBLE, Optional.of(host(State.COOLDOWN, 7, 1000)), 990);
        assertEquals(WarpRecovery.Fate.ARRIVE, arrived.fate());
    }

    /** His record is of a later warp: the one she joined is over, and how it ended is not known. */
    @Test
    void guestOfAHostsEarlierWarpDropsOut() {
        WarpRecovery.GuestFate fate = WarpRecovery.guest(BUBBLE, Optional.of(host(State.TRANSIT, 8, 100)), 700);
        assertEquals(WarpRecovery.Fate.DROP_OUT, fate.fate());
        assertEquals(700, fate.permille());
    }

    /** A guest's bubble belongs to her warp: it goes with the warp, whichever way it ends. */
    @Test
    void aBubbleEndsWithHerWarp() {
        WarpRecord inBubble = guest(State.TRANSIT);
        assertEquals(Optional.of(BUBBLE), inBubble.bubble());
        assertEquals(Optional.of(BUBBLE), inBubble.edit().to(State.DROPPING_OUT, 20).build().bubble());
        assertEquals(Optional.empty(), inBubble.edit().to(State.COOLDOWN, 20).build().bubble());
        assertEquals(Optional.empty(), in(State.TRANSIT).bubble(), "no ship is a guest unless she joined");
        WarpRecord.Builder own = in(State.TRANSIT).edit();
        own.bubble = Optional.of(new WarpRecord.Bubble(SHIP, 7, BubbleSlots.Side.ABOVE, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, own::build, "a ship is never her own guest");
        assertThrows(IllegalArgumentException.class, () -> new WarpRecord.Bubble(HOST, 0, BubbleSlots.Side.ABOVE, 0,
                0, 0, 0), "she joined one of his warps");
    }

    @Test
    void aJoinIsJournalledWithTheBubbleItMakes() {
        assertThrows(IllegalArgumentException.class, () -> new WarpJournal(SHIP, 1, WarpJournal.Stage.JOIN_INTENT,
                3, Optional.of(new WorldPoint(1, 2, 3)), 3, Optional.empty()), "a join names the bubble");
        assertThrows(IllegalArgumentException.class, () -> new WarpJournal(SHIP, 1, WarpJournal.Stage.JOIN_INTENT,
                3, Optional.empty(), 3, Optional.of(BUBBLE)), "and where the move puts her");
        assertThrows(IllegalArgumentException.class, () -> new WarpJournal(SHIP, 1, WarpJournal.Stage.IN_CORRIDOR,
                3, Optional.of(new WorldPoint(1, 2, 3)), 3, Optional.of(BUBBLE)), "only a join names one");
        assertEquals(Optional.empty(), at(WarpJournal.Stage.IN_CORRIDOR).orElseThrow().joining());
    }
}
