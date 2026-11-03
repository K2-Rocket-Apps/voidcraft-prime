package dev.voidcraft.model.firecontrol;

import java.util.Objects;

/**
 * What became of each mount one bank fire named, counted per bank (Issue #272, ADR-0071): the words
 * a gunner acts on, one counter each, so a salvo that fired six of ten says why the other four did not.
 *
 * <p>Ordinals ride the fire-result wire in declaration order, so constants are appended, never inserted.
 */
public enum SalvoCount {
    /** The mount fired: its shot was paid for and queued, or its round launched. */
    FIRED,
    /** A shot that fired struck a ship: a shield face or a hull. */
    HIT,
    /** The target lies outside the mount's arc. */
    NOT_BEARING,
    /** The mount is cycling, charging its capacitor, or tripped on heat. */
    COOLING,
    /** The launcher's magazine is empty or missing. */
    RELOADING,
    /** The mount's capacitor is empty and no power reaches it. */
    NO_POWER,
    /** The mount's line meets this ship's own hull first; the interlock held it. */
    OWN_HULL,
    /** The mount is damaged, destroyed, switched off, gone, or cannot fire what it holds. */
    OFFLINE,
    /** The command named more mounts than one press may fire; this one waits for the next press. */
    HELD,
    /** Nothing is designated for a mount that needs a target to fire. */
    NO_TARGET,
    /** The target bears but lies beyond the mount's reach (ADR-0095). */
    OUT_OF_RANGE,
    /** The ship is cloaked, or settling after a stealth field dropped (ADR-0148). */
    CLOAKED;

    /**
     * The counter one refusal is tallied under.
     *
     * @param refusal why a mount did not fire
     * @return its counter; never {@link #FIRED} or {@link #HIT}
     */
    public static SalvoCount of(FireRefusal refusal) {
        return switch (Objects.requireNonNull(refusal, "refusal")) {
            case NOT_BEARING, OUT_OF_ARC -> NOT_BEARING;
            case COOLDOWN, NO_CHARGE, OVERHEATED -> COOLING;
            case MAGAZINE_EMPTY, NO_MAGAZINE -> RELOADING;
            case NO_POWER -> NO_POWER;
            case OWN_HULL_IN_LINE -> OWN_HULL;
            case FAN_OUT_LIMIT, RATE_LIMITED -> HELD;
            case NO_DESIGNATION, LOCK_REQUIRED -> NO_TARGET;
            case OUT_OF_RANGE -> OUT_OF_RANGE;
            case CLOAKED, STEALTH_RECOVERY -> CLOAKED;
            case INOPERATIVE, MOUNT_UNAVAILABLE, NO_MOUNT, REJECTED, SHIP_UNAVAILABLE, NOT_AT_CONSOLE,
                    NOT_PERMITTED -> OFFLINE;
        };
    }
}
