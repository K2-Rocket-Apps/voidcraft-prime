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
    NOT_BULKHEAD
}
