package dev.voidcraft.bootstrap.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.warp.WarpCorePhase;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.State;
import org.junit.jupiter.api.Test;

/** ADR-0185: what each drive core shows, from the ship's committed warp state alone. */
class WarpCoreProjectionTest {

    @Test
    void aCoreWhoseDriveIsNotChosenIsDormantWhateverTheDriveIsDoing() {
        for (State state : State.values()) {
            assertEquals(WarpCorePhase.DORMANT, WarpCoreProjection.phaseOf(Kind.TRANSWARP, state, Kind.RIPTIDE,
                    Kind.RIPTIDE, true), state.toString());
            assertEquals(WarpCorePhase.DORMANT, WarpCoreProjection.phaseOf(Kind.RIPTIDE, state, Kind.NORMAL,
                    Kind.NORMAL, true), state.toString());
        }
    }

    @Test
    void theChosenCoreIsSelectedThenChargingThenEngaged() {
        assertEquals(WarpCorePhase.SELECTED, WarpCoreProjection.phaseOf(Kind.RIPTIDE, State.IDLE, Kind.RIPTIDE,
                Kind.RIPTIDE, true));
        for (State state : new State[] {State.VALIDATING, State.CHARGING, State.READY}) {
            assertEquals(WarpCorePhase.CHARGING, WarpCoreProjection.phaseOf(Kind.RIPTIDE, state, Kind.RIPTIDE,
                    Kind.RIPTIDE, true), state.toString());
        }
        for (State state : new State[] {State.ENGAGING, State.TRANSIT, State.ARRIVING, State.DROPPING_OUT}) {
            assertEquals(WarpCorePhase.ENGAGED, WarpCoreProjection.phaseOf(Kind.TRANSWARP, state, Kind.TRANSWARP,
                    Kind.TRANSWARP, true), state.toString());
        }
        assertEquals(WarpCorePhase.SELECTED, WarpCoreProjection.phaseOf(Kind.TRANSWARP, State.COOLDOWN,
                Kind.TRANSWARP, Kind.TRANSWARP, true));
    }

    @Test
    void anEmergencyWarpThatFellBackToWarpLeavesItsCoreSelectedNotCharging() {
        assertEquals(WarpCorePhase.SELECTED, WarpCoreProjection.phaseOf(Kind.TRANSWARP, State.CHARGING,
                Kind.TRANSWARP, Kind.NORMAL, true));
    }

    @Test
    void aDamagedCoreShowsItsDamageWhateverTheDrive() {
        for (State state : State.values()) {
            assertEquals(WarpCorePhase.DAMAGED, WarpCoreProjection.phaseOf(Kind.TRANSWARP, state, Kind.TRANSWARP,
                    Kind.TRANSWARP, false), state.toString());
        }
    }

    @Test
    void theWriteBudgetIsSharedByEveryShipInATick() {
        var budget = new WarpCoreProjection.Budget();
        for (int i = 0; i < WarpCoreProjection.WRITES_PER_TICK; i++) {
            assertTrue(budget.take(), "write " + i);
        }
        assertFalse(budget.take(), "the 33rd write waits for the next tick");
        budget.reset();
        assertTrue(budget.take());
        assertEquals(32, WarpCoreProjection.WRITES_PER_TICK);
    }
}
