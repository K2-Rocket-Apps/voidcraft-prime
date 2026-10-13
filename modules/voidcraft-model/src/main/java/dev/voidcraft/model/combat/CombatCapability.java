package dev.voidcraft.model.combat;

/**
 * A capability whose loss mission-kills a ship (ADR-0121 D2). A ship is judged only on what she has
 * fielded: a capability she never had available is never lost, so a target drone with no weapons
 * is not mission-killed by having none.
 */
public enum CombatCapability {

    /** A weapon mount or launcher that can fire, or be powered to fire. */
    WEAPONS,

    /** A thruster or engine that can be powered. */
    PROPULSION,

    /** Generation (or storage) actually delivering power on some network. */
    POWER
}
