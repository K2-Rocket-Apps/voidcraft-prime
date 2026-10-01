package dev.voidcraft.model.atmosphere;

/** The latest named automatic/manual bulkhead decision for diagnostics and crew feedback. */
public enum BulkheadOutcome {
    MANUAL_OPEN,
    MANUAL_CLOSED,
    AUTOMATIC_ARMED,
    AUTOMATIC_CLOSED,
    OBSTRUCTED,
    UNPOWERED,
    DAMAGED,
    COMMIT_CONFLICT,
    NOT_BULKHEAD,

    /**
     * The pressure interlock refused to open this door: its two sides differ by more than the
     * rated threshold, so opening it would vent the higher side into the lower one.
     *
     * <p>Appended last on purpose. {@code DecompressionStatePacket} writes this enum by ordinal,
     * so a value inserted anywhere else would silently re-label every already-encoded outcome.
     */
    PRESSURE_INTERLOCK,
    /** An automatic door opened for a crew member who walked up to it (Issue #279, ADR-0049 D8). */
    PRESENCE_OPENED,
    /** An automatic door closed behind a crew member who has gone (Issue #279, ADR-0049 D8). */
    PRESENCE_CLOSED
}
