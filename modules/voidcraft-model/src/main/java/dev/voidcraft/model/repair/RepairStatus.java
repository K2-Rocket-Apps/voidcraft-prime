package dev.voidcraft.model.repair;

/** The lifecycle of one repair action, derived only by the server. */
public enum RepairStatus {
    STARTED,
    READY_TO_COMMIT,
    COMPLETED,
    INTERRUPTED,
    REFUSED
}
