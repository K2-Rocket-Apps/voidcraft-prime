package dev.voidcraft.model.firecontrol;

/**
 * Why a press of a fire or launch key fired nothing, in the words an operator acts on.
 *
 * <p>Each one maps from exactly one layer's own answer: the console's own check before anything is
 * submitted, the station pipeline's stage 0 to 9 refusal, or the weapon or launcher system's
 * refusal at stage 10. The mapping keeps the detail the station taxonomy flattens: a cooldown and
 * an overheat are both {@code INSUFFICIENT_RESOURCE} to the pipeline, and different problems to a
 * gunner.
 */
public enum FireRefusal {
    /** The ship has no mount of this kind for the key to fire. */
    NO_MOUNT,
    /** A guided round needs a target, and the seat has designated nothing it can still see. */
    NO_DESIGNATION,
    /** The chambered round follows a lock and the launch named no target. */
    LOCK_REQUIRED,
    /** The aim is outside the mount's arc. */
    OUT_OF_ARC,
    /** The mount is still cycling from its last shot. */
    COOLDOWN,
    /** The capacitor holds less than one shot, and power is reaching it. */
    NO_CHARGE,
    /** The capacitor holds less than one shot, and no power is reaching it. */
    NO_POWER,
    /** The mount has tripped on heat and will not fire until it cools. */
    OVERHEATED,
    /** The mount is damaged, destroyed, or switched off. */
    INOPERATIVE,
    /** The launcher's magazine has no round in it. */
    MAGAZINE_EMPTY,
    /** No magazine feeds the launcher. */
    NO_MAGAZINE,
    /** The mount the key named no longer exists on this ship. */
    MOUNT_UNAVAILABLE,
    /** This seat does not hold this console's control lease, or is no longer seated. */
    NOT_AT_CONSOLE,
    /** This seat's role may not fire weapons. */
    NOT_PERMITTED,
    /** Presses are arriving faster than the station accepts them. */
    RATE_LIMITED,
    /** The ship is not loaded or is between lifecycle states. */
    SHIP_UNAVAILABLE,
    /** Any other station refusal. */
    REJECTED
}
