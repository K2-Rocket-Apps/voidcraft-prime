package dev.voidcraft.domain.atmosphere;

/** Named refusal from the P3 door-command intake. */
public enum DoorRequestFault {
    SHIP_UNKNOWN,
    SHIP_NOT_ACTIVE,
    EPOCH_SUPERSEDED,
    COMPONENT_UNKNOWN,
    NOT_A_DOOR,
    AUTOMATIC_REQUIRES_BULKHEAD,
    TOPOLOGY_UNAVAILABLE,
    QUEUE_FULL
}
