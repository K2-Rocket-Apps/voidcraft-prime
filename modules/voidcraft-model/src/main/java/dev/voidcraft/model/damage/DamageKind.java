package dev.voidcraft.model.damage;

/**
 * How a hit occupies space.
 *
 * <p>A ray walks cells along the incoming vector. A blast occupies an integer Euclidean ball
 * about the impact cell. Production weapons choose one; this issue does not author them.
 */
public enum DamageKind {

    /** Grid walk along the incoming model-space vector. */
    RAY,

    /** Bounded ball about the impact cell. */
    BLAST
}
