package dev.voidcraft.model.atmosphere;

/** Durable control policy for one pressure or blast door. */
public enum DoorControlMode {
    /** Crew explicitly commanded the door open. */
    MANUAL_OPEN,

    /** Crew explicitly commanded the door closed. */
    MANUAL_CLOSED,

    /** A graded blast door may close itself when a pressure hazard is detected. */
    AUTOMATIC
}
