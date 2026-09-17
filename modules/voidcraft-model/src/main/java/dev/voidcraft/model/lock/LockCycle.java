package dev.voidcraft.model.lock;

import java.util.Objects;

/**
 * One lock's position in its own cycle: the state, how far an acquisition has got, and the two
 * clocks that decide when a failing lock finally gives up.
 *
 * <p>This is the whole of a lock's mutable arithmetic. It carries no identity — not the observer,
 * not the target, not a tick — so it can be reasoned about and tested as a pure value, and the
 * server-side record that does carry identity holds one of these rather than eight loose fields.
 *
 * @param state where the lock sits
 * @param progressPermille how far acquisition has got, 0 to 1000
 * @param graceTicksRemaining how many ticks a degraded lock has left before it breaks, non-negative
 * @param retentionTicksRemaining how many ticks a broken lock has left before it is released,
 *     non-negative
 */
public record LockCycle(
        LockState state,
        int progressPermille,
        int graceTicksRemaining,
        int retentionTicksRemaining) {

    public LockCycle {
        Objects.requireNonNull(state, "state");
        if (progressPermille < 0 || progressPermille > 1000) {
            throw new IllegalArgumentException(
                    "progressPermille must be 0..1000, got " + progressPermille);
        }
        if (graceTicksRemaining < 0) {
            throw new IllegalArgumentException(
                    "graceTicksRemaining must not be negative, got " + graceTicksRemaining);
        }
        if (retentionTicksRemaining < 0) {
            throw new IllegalArgumentException(
                    "retentionTicksRemaining must not be negative, got " + retentionTicksRemaining);
        }
        if (state == LockState.LOCKED && progressPermille != 1000) {
            throw new IllegalArgumentException("a held lock is fully acquired by definition");
        }
    }

    /**
     * Whether this cycle may steer a weapon.
     *
     * @return true when the state guides
     */
    public boolean guiding() {
        return state.guiding();
    }
}
