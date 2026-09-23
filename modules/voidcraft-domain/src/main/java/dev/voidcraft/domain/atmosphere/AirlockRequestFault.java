package dev.voidcraft.domain.atmosphere;

/** Named refusal from the P3 airlock-cycle intake. */
public enum AirlockRequestFault {
    SHIP_UNKNOWN,
    SHIP_NOT_ACTIVE,
    EPOCH_SUPERSEDED,
    COMPONENT_UNKNOWN,

    /**
     * The named component exists but is not an airlock controller.
     *
     * <p>Merged with {@link #COMPONENT_UNKNOWN} by the station handler for the reason stage 9
     * already merges its pair: two distinguishable refusals let a lease holder enumerate component
     * keys and read back each one's type.
     */
    NOT_AN_AIRLOCK_CONTROLLER,

    /** The per-ship cycle budget for this tick is already spent. */
    QUEUE_FULL
}
