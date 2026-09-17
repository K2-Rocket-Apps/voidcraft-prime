package dev.voidcraft.contract.lock;

import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.Objects;

/**
 * One seat's view of one of its own locks.
 *
 * <p>Everything here is something the observer already owns. The contact is their own opaque
 * handle, minted per observer, exactly as {@code ContactProjection} carries one. The state and the
 * cause are facts about their own lock. The delivered quality is what their own guidance may steer
 * by, and the progress is how far their own acquisition has got. The band is what their own suite
 * measured against this lock.
 *
 * <p><b>It cannot name the target, and the reason is the classpath rather than a check.</b> ADR-0002
 * lets {@code voidcraft-contract} name {@code voidcraft-model} and nothing else, so the server-side
 * {@code LockRecord} and the {@code TargetSolution} it holds — which do carry the target's
 * {@code ShipKey}, its component identities, and the believed aim point guidance steers by — are
 * not on this module's compile classpath at all. A component that named one would not compile here.
 * That is the structural guarantee; no validator in this file does it or could.
 *
 * <p>The band is a band for the reason {@link InterferenceBand} gives: a permille strength falls
 * off with range, so an exact number is a range-finder on the emitter arriving through the one
 * channel a jammed crew is legitimately owed.
 *
 * @param contact the observer's own opaque handle on the locked contact
 * @param state where the lock sits in its lifecycle
 * @param cause why it last moved
 * @param deliveredQualityPermille what the observer's guidance may steer by, 0 to 1000, and zero
 *     whenever the state does not guide
 * @param progressPermille how far this observer's acquisition has got, 0 to 1000
 * @param interference how hard this observer's own suite is being interfered with on this lock
 */
public record LockProjection(
        ContactToken contact,
        LockState state,
        LockCause cause,
        int deliveredQualityPermille,
        int progressPermille,
        InterferenceBand interference) {

    /**
     * The largest number of locks one Science report may carry.
     *
     * <p>A format headroom constant rather than a derived one, on {@code MAXIMUM_CONTACTS}'
     * pattern: it sits well above {@code LockTuning}'s shipped per-seat cap so that retuning how
     * many locks a seat may hold is a data change rather than a wire-format change, and it bounds
     * a decode before anything is allocated.
     */
    public static final int MAXIMUM_PER_OBSERVER = 16;

    public LockProjection {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(interference, "interference");
        requirePermille(deliveredQualityPermille, "deliveredQualityPermille");
        requirePermille(progressPermille, "progressPermille");
        if (!state.guiding() && deliveredQualityPermille != 0) {
            throw new IllegalArgumentException(
                    "a " + state + " lock delivers nothing, got " + deliveredQualityPermille);
        }
    }

    /**
     * Whether this lock may steer a weapon.
     *
     * @return true when the state guides
     */
    public boolean guiding() {
        return state.guiding();
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
