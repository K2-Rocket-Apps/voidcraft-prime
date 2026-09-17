package dev.voidcraft.model.lock;

import java.util.Objects;

/**
 * One tick of a lock: why it changed, and what it changed into.
 *
 * <p>The cause travels with the result rather than being recomputed by whoever wants to explain
 * the change. A diagnostic that re-derives "it must have been jammed" from the numbers is a second
 * implementation of the attribution rule, and the two drift.
 *
 * @param cause why the lock moved
 * @param cycle where it moved to
 */
public record LockStep(LockCause cause, LockCycle cycle) {

    public LockStep {
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(cycle, "cycle");
    }
}
