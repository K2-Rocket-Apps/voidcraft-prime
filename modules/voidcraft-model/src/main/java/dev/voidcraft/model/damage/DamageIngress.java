package dev.voidcraft.model.damage;

/** Provenance class for an authoritative damage interaction. */
public enum DamageIngress {

    /**
     * A first-order interaction carrying its physical world-space origin.
     *
     * <p>The authoritative shield boundary, not the producer, determines whether this origin is
     * outside the field and crosses inward. Beams, projectiles, TNT, and later source types all
     * use this value.</p>
     */
    PRIMARY,

    /**
     * A committed volatile-material consequence already inside the shield field.
     *
     * <p>This is an engine-derived queue fact, never an ingress verdict a public caller may submit.
     */
    INTERNAL_SECONDARY,

    /**
     * A source-less request decoded from the pre-boundary persistence schema.
     *
     * <p>New producers must never use this value. It retains the prior point-classification rule
     * only long enough to drain durable work saved before source origins were persisted.</p>
     */
    LEGACY_EXTERNAL,

    /**
     * A physical primed-TNT detonation. Its source is checked against the rendered bubble before
     * boundary interception: a detonation inside that bubble is already past its collision surface,
     * including the space between the shell and the fitted field box.
     */
    PRIMED_TNT,

    /**
     * A primed TNT physically touched a charged shield before detonating. Its original crossing
     * follows the ship-local face if resolution is deferred while the ship moves; its blast centre
     * remains the physical world point where Minecraft detonated it.
     */
    PRIMED_TNT_SHIELD_CONTACT,

    /**
     * Heat the environmental engine has already attenuated through the thermal shield.
     *
     * <p>The weapon shield boundary is not asked again: the heat that produced the damage band
     * already passed that block. Hull-field polarization still applies. Appended so persisted
     * ordinals of the earlier ingresses stay valid.</p>
     */
    ENVIRONMENT,

    /** Unspent share of a committed ray, starting behind the last contact in its paid prefix. */
    INTERNAL_RAY_SUFFIX
}
