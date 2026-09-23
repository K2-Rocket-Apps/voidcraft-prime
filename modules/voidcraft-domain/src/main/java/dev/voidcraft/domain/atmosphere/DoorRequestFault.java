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
    QUEUE_FULL,

    /**
     * The pressure interlock refuses to open this door: its two sides differ by more than the
     * rated threshold.
     *
     * <p>Transient, and answered as such at the station: the differential is a fact about the ship
     * right now, and the ordinary way to clear it is to cycle the airlock rather than to give up.
     * The P3 intake answers it from the last published gas solve so a console gets told at once;
     * the authoritative decision is retaken in P6 against a clean topology, because an admitted
     * request is not an agreed outcome.
     */
    PRESSURE_INTERLOCK
}
