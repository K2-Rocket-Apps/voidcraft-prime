package dev.voidcraft.model.weapon;

/** Why a fire or charge request was refused. */
public enum WeaponFaultCode {
    /** The named weapon component does not exist on this ship. */
    WEAPON_UNKNOWN,
    /** The weapon is neither OPERATIONAL nor DEGRADED (INOPERATIVE or DESTROYED). */
    INOPERATIVE,
    /** The weapon fired too recently. */
    ON_COOLDOWN,
    /** The capacitor does not hold enough energy for a shot. */
    INSUFFICIENT_CHARGE,
    /** Heat is at or above the tripping threshold. */
    OVERHEATED,
    /** The requested aim direction is outside the weapon's arc tolerance. */
    OUT_OF_ARC,
    /**
     * The shot's line meets the firing ship's own hull before anything else (Issue #272, ADR-0071):
     * the own-hull interlock refused it before anything was spent. Appended, so every ordinal a
     * readiness report already carries keeps its meaning.
     */
    OWN_HULL_IN_LINE
}
