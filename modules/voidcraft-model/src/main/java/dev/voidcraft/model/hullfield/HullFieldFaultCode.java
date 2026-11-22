package dev.voidcraft.model.hullfield;

/**
 * Why a hull field command, or a breach field, was refused or failed (ADR-0148). Ordinals are append-only.
 */
public enum HullFieldFaultCode {
    /** The ship is not loaded or was replaced. */
    SHIP_UNKNOWN,
    /** No working hull field emitter is aboard. */
    NO_EMITTER,
    /** No working cloaking device is aboard. */
    NO_DEVICE,
    /** The emitters or devices are not served power. */
    UNPOWERED,
    /** An emitter or device has tripped on heat. */
    OVERHEATED,
    /** A field cannot come up while a shield region is still raised. */
    SHIELDS_STILL_UP,
    /** Weapons and shields are locked out while the hull settles after a field dropped. */
    IN_RECOVERY,
    /** Camouflage and the cloak cannot both be up; drop one first. */
    MODE_EXCLUSIVE,
    /** The hole is larger than any covering emitter can span. */
    TOO_LARGE,
    /** The ship already holds as many breach fields as its best emitter can. */
    CLUSTER_LIMIT,
    /** The hole is outside every emitter's coverage. */
    NOT_COVERED,
    /** An operator cleared the ship's fields ({@code /voidcraftdev defense <ship> fields clear}). */
    CLEARED,
    /** The responsible emitter was destroyed and no other covers the hole. */
    EMITTER_LOST,
    /** The field's integrity ran out. */
    INTEGRITY_EXHAUSTED,
    /** A value outside what the console offers. */
    INVALID_VALUE,
    /** The field cannot hold under the engine load. */
    UNSTABLE,
    /** A full cloak forbids firing. */
    CLOAKED,
    /** The ship fights in a Fleet Battle, where camouflage and the cloak are not allowed (the owner's ruling). */
    MATCH_FORBIDS,
    /** The ship is in warp, where the cloak may not be raised (the owner's ruling, Issue #43). */
    IN_WARP
}
