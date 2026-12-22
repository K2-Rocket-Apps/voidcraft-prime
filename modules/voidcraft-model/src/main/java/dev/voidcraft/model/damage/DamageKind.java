package dev.voidcraft.model.damage;

/**
 * How a hit occupies cells.
 *
 * <p>{@link #SECONDARY_BLAST} is geometrically identical to {@link #BLAST}. It exists so the
 * pipeline can tell, from the hit alone, that this volume already <em>is</em> a follow-up and must
 * not propose another. That is what bounds the secondary-explosion stage to one level without a
 * depth counter and without a recursion inside a single plan.
 */
public enum DamageKind {

    /** A ray walked from the impact point along the incoming direction. */
    RAY,

    /** An integer Euclidean ball about the impact cell. */
    BLAST,

    /** A ball proposed by a destroyed volatile material. Proposes no further blast. */
    SECONDARY_BLAST,

    /** An ordered server-planned patch of explicitly named cells. */
    CONTACT,

    /**
     * Stellar heat that has already passed the thermal shield and is soaking the outer skin.
     *
     * <p>Geometrically a ray. It proposes no secondary blast: heat does not detonate a volatile
     * cell the way a weapon hit does. Appended so persisted ordinals of the earlier kinds stay
     * valid.</p>
     */
    ENVIRONMENT;

    /**
     * Whether this kind enumerates a ball rather than walking a ray.
     *
     * @return true for {@link #BLAST} and {@link #SECONDARY_BLAST}
     */
    public boolean enumeratesVolume() {
        return switch (this) {
            case BLAST, SECONDARY_BLAST -> true;
            case RAY, CONTACT, ENVIRONMENT -> false;
        };
    }

    /**
     * Whether a destroyed volatile cell in this hit may propose a follow-up.
     *
     * @return false for {@link #SECONDARY_BLAST} and {@link #ENVIRONMENT}
     */
    public boolean mayProposeSecondary() {
        return switch (this) {
            case RAY, BLAST, CONTACT -> true;
            case SECONDARY_BLAST, ENVIRONMENT -> false;
        };
    }
}
