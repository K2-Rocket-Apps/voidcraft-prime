package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
