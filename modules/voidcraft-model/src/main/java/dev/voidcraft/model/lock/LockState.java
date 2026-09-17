package dev.voidcraft.model.lock;

/**
 * Where one seat's lock on one target sits in its lifecycle.
 *
 * <p>Before Issue #36 a "lock" was not a state at all: {@code TargetSolutionService} computed a
 * quality from the observer's contact whenever anybody asked, so a target became lockable and
 * unlockable in the same tick that its confidence crossed a threshold, and acquiring a lock cost
 * nothing but having looked. These states are what make acquisition a commitment — a lock is
 * earned over time, held against conditions, degraded before it is lost, and retained briefly so a
 * momentary interruption is not a fresh acquisition.
 *
 * <p>{@link #UNLOCKED} and {@link #RELEASED} are the two states that hold no record: the first has
 * nothing yet and the second no longer exists.
 */
public enum LockState {

    /** No lock. The state a target occupies before a seat designates it and after release. */
    UNLOCKED,

    /** Designated and accumulating progress; not yet good enough to guide anything. */
    ACQUIRING,

    /** Held at or above the hold threshold. */
    LOCKED,

    /** Held below the hold threshold, guiding at a penalty, on a grace clock. */
    DEGRADED,

    /** Lost. Retained only so a reacquisition is cheaper than a fresh acquisition. */
    BROKEN,

    /** Gone: the crew let go, the target left, or the seat ended. Terminal. */
    RELEASED;

    /**
     * Whether a lock in this state may steer a weapon.
     *
     * <p>An acquisition in progress deliberately may not. That is the whole gameplay claim of a
     * lock taking time: a launch during acquisition is an unguided launch.
     *
     * @return true when guidance may consume this lock's quality
     */
    public boolean guiding() {
        return this == LOCKED || this == DEGRADED;
    }

    /**
     * Whether the server holds a record for a lock in this state.
     *
     * @return true for the four states that occupy a slot in the registry
     */
    public boolean retained() {
        return this == ACQUIRING || this == LOCKED || this == DEGRADED || this == BROKEN;
    }
}
