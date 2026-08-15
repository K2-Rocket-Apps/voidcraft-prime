package dev.voidcraft.model.station;

/**
 * Whether a station's control lease admits more than one holder at a time.
 *
 * <p>This is a property of the station, declared when it is bound, not of the actor asking for it.
 * A shared station is how two damage-control operators work the same deck without either of them
 * being able to lock the other out; an exclusive station is how two pilots do not fight over the
 * stick.
 */
public enum ControlSharing {

    /** One live lease at a time. A second acquire is denied, or takes over if entitled. */
    EXCLUSIVE,

    /** Several concurrent leases, each independently validated per command. */
    SHARED
}
