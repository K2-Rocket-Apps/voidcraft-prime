package dev.voidcraft.model.damage;

/**
 * What the energy a body stops does to a living target (ADR-0149).
 *
 * <p>The effect never changes how a shot meets the world: every energy weapon, a stun discharge included, is a real
 * shot that a shield field, a hull field, a block or a body stops. It decides only what the energy a living body
 * absorbs becomes: health lost, or a stun dose.
 */
public enum PersonnelEffect {

    /** Absorbed energy becomes health lost, through vanilla armour. */
    LETHAL,

    /** Absorbed energy becomes a stun dose; no health is lost. */
    STUN
}
