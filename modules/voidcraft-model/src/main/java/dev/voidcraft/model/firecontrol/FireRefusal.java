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
    /**
     * The capacitor holds less than one shot, and no power is reaching it; or (Issue #239) a tube was
     * not served its launch power.
     */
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
    REJECTED,
    /**
     * The shot's line meets this ship's own hull first, so the own-hull interlock refused it and
     * nothing was spent (Issue #272, ADR-0071). Appended after every value an older client knows.
     */
    OWN_HULL_IN_LINE,
    /**
     * A bank fire's target lies outside this mount's arc: a phaser array's class arc, a turret's
     * tolerance, a spinal mount's axis, or 45 degrees either side of a tube's facing (ADR-0071).
     */
    NOT_BEARING,
    /**
     * One bank-fire command names more mounts than it may fan out to (ADR-0071's 64), and this one
     * was held back; it fires on the next press.
     */
    FAN_OUT_LIMIT,
    /**
     * A bank fire's target bears, but lies farther from this mount than its shot reaches, even allowing for
     * the target's hull reaching toward it (ADR-0095). Across a 523 m hull the strips on her far side bear on
     * a ship off her beam and could never reach it; they no longer fire into empty space.
     */
    OUT_OF_RANGE,
    /** The ship is under a full cloak, or one is coming up (ADR-0148): a cloaked ship cannot fire. */
    CLOAKED,
    /** A stealth field has just dropped; weapons come back when the hull has settled (ADR-0148). */
    STEALTH_RECOVERY
}
