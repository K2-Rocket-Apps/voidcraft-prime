package dev.voidcraft.model.power;

/**
 * Engineering load-shedding rank for one consumer.
 *
 * <p>Lower {@link #ordinal()} is served first. {@link #SHED} is the first band dropped when a
 * network cannot meet demand; {@link #CRITICAL} is the last. Desired-state priority commands
 * coalesce, so a later packet in the same tick replaces an earlier one rather than stacking.
 */
public enum PowerPriority {

    /** Life-support and other loads that shed only after every other band is gone. */
    CRITICAL,

    /** Propulsion and similarly operational loads. Default for attached actuators. */
    HIGH,

    /** Ordinary consumers. Default for {@link PowerNodeRole#CONSUMER} nodes. */
    NORMAL,

    /** Convenience loads that shed before ordinary demand. */
    LOW,

    /** Explicitly first-to-drop; used for discretionary or test loads. */
    SHED
}
