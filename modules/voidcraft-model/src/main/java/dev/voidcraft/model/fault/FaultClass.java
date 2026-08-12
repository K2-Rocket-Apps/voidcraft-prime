package dev.voidcraft.model.fault;

/**
 * The three error classes ADR-0002 Decision D4 declares.
 *
 * <p>The record is explicit that "an error kind with no declared class is refused rather than
 * swallowed", so every {@link FaultCode} names one of these and a test asserts it.
 */
public enum FaultClass {

    /** Retry on a later tick, bounded attempts, then escalate. */
    TRANSIENT(true),

    /** The subsystem is disabled for that ship, the ship stays playable, an alert is raised. */
    DEGRADED(false),

    /** The ship is quarantined as {@code MISSING}, state preserved, no further commands. */
    FATAL_FOR_SHIP(false);

    private final boolean retryable;

    FaultClass(boolean retryable) {
        this.retryable = retryable;
    }

    /**
     * Whether a caller should try the same call again on a later tick.
     *
     * @return true only for {@link #TRANSIENT}
     */
    public boolean isRetryable() {
        return retryable;
    }
}
