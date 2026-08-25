package dev.voidcraft.model.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.MunitionKind;
import org.junit.jupiter.api.Test;

class MagazineStateTest {

    private final MagazineTuning tuning = MagazineTuning.torpedoMagazineDefaults();

    @Test
    void initialStartsFullWithNoReloadInProgress() {
        MagazineState state = MagazineState.initial(tuning, MunitionKind.TORPEDO);
        assertEquals(tuning.capacity(), state.roundsLoaded());
        assertEquals(0, state.reloadTicksRemaining());
        assertEquals(MunitionKind.TORPEDO, state.loadedKind());
    }

    @Test
    void consumeOneRoundDecrementsRoundsLoaded() {
        MagazineState full = MagazineState.initial(tuning, MunitionKind.TORPEDO);
        MagazineResult<MagazineState> result = full.consumeOneRound();
        assertTrue(result.isAvailable());
        assertEquals(tuning.capacity() - 1, result.orElseThrow().roundsLoaded());
    }

    @Test
    void consumeOneRoundRefusesAtZeroWithoutMutating() {
        MagazineState empty = new MagazineState(0, tuning.reloadTicksPerRound(), MunitionKind.TORPEDO);
        MagazineResult<MagazineState> result = empty.consumeOneRound();
        assertFalse(result.isAvailable());
        assertEquals(MagazineFaultCode.EMPTY, result.fault().orElseThrow());
        // Refusal must not mutate: the original state (records are immutable, but assert the
        // invariant explicitly) still reports zero rounds.
        assertEquals(0, empty.roundsLoaded());
    }

    @Test
    void tickReloadDoesNotRestoreBeforeTheCountReachesZero() {
        MagazineState reloading = new MagazineState(tuning.capacity() - 1, 3, MunitionKind.TORPEDO);
        MagazineState afterOneTick = reloading.tickReload(tuning);
        assertEquals(tuning.capacity() - 1, afterOneTick.roundsLoaded());
        assertEquals(2, afterOneTick.reloadTicksRemaining());
    }

    @Test
    void tickReloadRestoresOneRoundExactlyWhenCountReachesZero() {
        MagazineState almostReloaded = new MagazineState(tuning.capacity() - 1, 1, MunitionKind.TORPEDO);
        MagazineState afterFinalTick = almostReloaded.tickReload(tuning);
        assertEquals(tuning.capacity(), afterFinalTick.roundsLoaded());
        assertEquals(tuning.reloadTicksPerRound(), afterFinalTick.reloadTicksRemaining());
    }

    @Test
    void tickReloadNeverExceedsCapacity() {
        MagazineState full = MagazineState.initial(tuning, MunitionKind.TORPEDO);
        MagazineState afterTick = full.tickReload(tuning);
        assertEquals(tuning.capacity(), afterTick.roundsLoaded());
        assertEquals(0, afterTick.reloadTicksRemaining());
    }

    @Test
    void tickReloadStartsAFreshCountdownRatherThanInstantlyRestoringRightAfterDroppingBelowCapacity() {
        // Regression for the transition right after consumeOneRound() drops the magazine below
        // capacity while idle (reloadTicksRemaining == 0, as initial() leaves it): the round
        // must not reappear on the very next tick just because the countdown happened to already
        // read zero — it must take the full reloadTicksPerRound ticks, same as any other reload.
        MagazineState afterFirstShot =
                MagazineState.initial(tuning, MunitionKind.TORPEDO).consumeOneRound().orElseThrow();
        assertEquals(0, afterFirstShot.reloadTicksRemaining());
        MagazineState state = afterFirstShot;
        for (int tick = 0; tick < tuning.reloadTicksPerRound() - 1; tick++) {
            state = state.tickReload(tuning);
            assertEquals(tuning.capacity() - 1, state.roundsLoaded(),
                    "must not restore before the full reload count elapses (tick " + tick + ")");
        }
        state = state.tickReload(tuning);
        assertEquals(tuning.capacity(), state.roundsLoaded());
    }

    @Test
    void tickReloadTakesTheFullConfiguredCountToRestoreOneRoundFromAFreshCountdown() {
        // Reachability regression: starting from a freshly-reset countdown (as tickReload leaves
        // it after a prior restoration), the next round must not appear before
        // reloadTicksPerRound ticks have actually elapsed.
        MagazineState state = new MagazineState(
                tuning.capacity() - 1, tuning.reloadTicksPerRound(), MunitionKind.TORPEDO);
        for (int tick = 0; tick < tuning.reloadTicksPerRound() - 1; tick++) {
            state = state.tickReload(tuning);
            assertEquals(tuning.capacity() - 1, state.roundsLoaded(),
                    "must not restore before the full reload count elapses (tick " + tick + ")");
        }
        state = state.tickReload(tuning);
        assertEquals(tuning.capacity(), state.roundsLoaded());
    }
}
