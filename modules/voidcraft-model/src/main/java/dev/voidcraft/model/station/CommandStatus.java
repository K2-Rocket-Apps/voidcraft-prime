package dev.voidcraft.model.station;

/**
 * What happened to one submitted envelope.
 *
 * <p>{@link #APPLIED} is reached only after a handler has actually run against authoritative
 * state. ADR-0002 Decision D5 deleted a revision that acknowledged eleven unimplemented kinds
 * {@code APPLIED}; the distinction between {@link #ACCEPTED} and {@link #APPLIED} is what keeps
 * that from being expressible here.
 */
public enum CommandStatus {

    /** Validated and queued. The handler has not run yet. */
    ACCEPTED,

    /** A handler ran against authoritative state and the request took effect. */
    APPLIED,

    /** A validation stage refused it. The acknowledgement names the stage's reason. */
    REJECTED,

    /** A newer desired-state envelope of the same kind replaced it before it was drained. */
    SUPERSEDED
}
