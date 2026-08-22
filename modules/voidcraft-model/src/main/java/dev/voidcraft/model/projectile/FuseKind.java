package dev.voidcraft.model.projectile;

/** How a warhead decides when to detonate. */
public enum FuseKind {
    /** Detonates only on collision with a solid ship cell. */
    CONTACT,
    /** Detonates when within the warhead's proximity radius of its target, even without contact. */
    PROXIMITY,
    /** Detonates a fixed number of ticks after launch, whichever comes first with range/contact. */
    TIMED
}
