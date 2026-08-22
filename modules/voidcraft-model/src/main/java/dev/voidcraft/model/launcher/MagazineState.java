package dev.voidcraft.model.launcher;

import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;

/**
 * @param roundsLoaded rounds currently loaded, 0..tuning.capacity()
 * @param reloadTicksRemaining ticks until the next round is restored; 0 while idle (full, or no
 *     reload yet started)
 * @param loadedKind which munition family this magazine is loaded with
 */
public record MagazineState(int roundsLoaded, int reloadTicksRemaining, MunitionKind loadedKind) {

    public MagazineState {
        Objects.requireNonNull(loadedKind, "loadedKind");
        if (roundsLoaded < 0) {
            throw new IllegalArgumentException("roundsLoaded must not be negative, got " + roundsLoaded);
        }
        if (reloadTicksRemaining < 0) {
            throw new IllegalArgumentException(
                    "reloadTicksRemaining must not be negative, got " + reloadTicksRemaining);
        }
    }

    /** A freshly loaded magazine: full, no reload in progress. */
    public static MagazineState initial(MagazineTuning tuning, MunitionKind kind) {
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(kind, "kind");
        return new MagazineState(tuning.capacity(), 0, kind);
    }

    /**
     * Consumes one round. Refuses without mutating anything when the magazine is empty.
     *
     * @return the post-consume state, or a named fault
     */
    public MagazineResult<MagazineState> consumeOneRound() {
        if (roundsLoaded == 0) {
            return MagazineResult.unavailable(MagazineFaultCode.EMPTY);
        }
        return MagazineResult.available(new MagazineState(roundsLoaded - 1, reloadTicksRemaining, loadedKind));
    }

    /**
     * Advances one tick of reload progress: decrements {@code reloadTicksRemaining} toward zero;
     * once it reaches zero while {@code roundsLoaded < tuning.capacity()}, restores one round and
     * resets the countdown to {@code tuning.reloadTicksPerRound()}. Never exceeds {@code
     * tuning.capacity()}. Always succeeds — mirrors how {@code
     * WeaponPowerHeatMath.chargeTick}/{@link LauncherPowerHeatMath#chargeTick} always succeed and
     * only launch/fire-style methods can refuse, so this returns a bare {@link MagazineState}
     * rather than a {@link MagazineResult}.
     *
     * <p><b>Design choice:</b> {@link #consumeOneRound()} takes no {@link MagazineTuning}
     * parameter (per the plan) and therefore cannot seed {@code reloadTicksRemaining} at the
     * moment a round is spent, so a magazine that was idle at capacity (as {@link #initial}
     * leaves {@code reloadTicksRemaining} at 0) still reads 0 immediately after its first round
     * is consumed. Treating that bare 0 as "the countdown already reached zero" would let the
     * very first round after a shot regenerate for free on the next tick, while every later
     * round correctly waits the full {@code reloadTicksPerRound} — an asymmetry nothing in the
     * plan intends and its own test guidance ("only restores a round after the full
     * reloadTicksPerRound count") argues against. This method instead treats
     * {@code reloadTicksRemaining == 0} while below capacity as "no countdown started yet": that
     * call begins a fresh {@code reloadTicksPerRound}-tick countdown (counting this tick as the
     * first) rather than completing one, so restoring one round always costs exactly {@code
     * reloadTicksPerRound} calls to this method, with no additional state field needed.
     *
     * @param tuning the magazine's tuning
     * @return the next state
     */
    public MagazineState tickReload(MagazineTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (roundsLoaded >= tuning.capacity()) {
            return new MagazineState(roundsLoaded, 0, loadedKind);
        }
        int ticksBeforeThisTick = reloadTicksRemaining > 0 ? reloadTicksRemaining : tuning.reloadTicksPerRound();
        int nextTicks = ticksBeforeThisTick - 1;
        if (nextTicks <= 0) {
            return new MagazineState(roundsLoaded + 1, tuning.reloadTicksPerRound(), loadedKind);
        }
        return new MagazineState(roundsLoaded, nextTicks, loadedKind);
    }
}
