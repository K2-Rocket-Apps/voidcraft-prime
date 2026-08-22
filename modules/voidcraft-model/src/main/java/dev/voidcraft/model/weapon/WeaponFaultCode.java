package dev.voidcraft.model.weapon;

/** Why a fire or charge request was refused. */
public enum WeaponFaultCode {
    /** The named weapon component does not exist on this ship. */
    WEAPON_UNKNOWN,
    /** The request names a physics frame version older than the current one. */
    FRAME_VERSION_MISMATCH,
    /** The request names a component revision older than the current one. */
    STALE_REVISION,
    /** The weapon is DEGRADED/INOPERATIVE/DESTROYED. */
    INOPERATIVE,
    /** The weapon fired too recently. */
    ON_COOLDOWN,
    /** The capacitor does not hold enough energy for a shot. */
    INSUFFICIENT_CHARGE,
    /** Heat is at or above the tripping threshold. */
    OVERHEATED,
    /** The requested aim point is beyond the weapon's maximum range. */
    OUT_OF_RANGE,
    /** The requested aim direction is outside the weapon's arc tolerance. */
    OUT_OF_ARC
}
