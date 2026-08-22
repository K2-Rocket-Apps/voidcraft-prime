package dev.voidcraft.model.projectile;

/** Where a projectile is in its authoritative lifecycle. */
public enum ProjectilePhase {
    /** Travelling, guidance and collision are evaluated every tick. */
    IN_FLIGHT,
    /** Detonating this tick; the damage request has been (or is about to be) submitted. */
    DETONATING,
    /** Terminal: removed from the live registry next tick. */
    SPENT
}
