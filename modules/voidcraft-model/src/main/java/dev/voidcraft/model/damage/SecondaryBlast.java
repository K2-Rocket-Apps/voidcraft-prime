package dev.voidcraft.model.damage;

/**
 * What a material releases when it is destroyed.
 *
 * <p>This is the data half of the secondary-explosion stage. It is deliberately <em>not</em> a
 * recursion: a destroyed volatile cell proposes at most one follow-up {@code DamageHit}, that hit
 * is never resolved inside the plan that destroyed the cell, and a hit produced this way carries
 * no secondary of its own. One committed plan therefore causes at most one further plan, in a
 * later tick, admitted against a fresh budget like any other hit.
 *
 * @param radiusCells blast radius of the follow-up hit, zero for an inert material
 * @param energy energy of the follow-up hit, zero for an inert material
 */
public record SecondaryBlast(int radiusCells, int energy) {

    /** An inert material: destroying it proposes nothing. */
    public static final SecondaryBlast NONE = new SecondaryBlast(0, 0);

    public SecondaryBlast {
        if (radiusCells < 0 || radiusCells > DamageConfig.RADIUS_CEILING) {
            throw new IllegalArgumentException(
                    "secondary radius must be 0.." + DamageConfig.RADIUS_CEILING + ", got " + radiusCells);
        }
        if (energy < 0 || energy > MaterialProfile.MAX_ENERGY) {
            throw new IllegalArgumentException(
                    "secondary energy must be 0.." + MaterialProfile.MAX_ENERGY + ", got " + energy);
        }
        if ((radiusCells == 0) != (energy == 0)) {
            // A radius with no energy destroys nothing and an energy with no radius has nowhere to
            // go; either alone is a data defect that would silently do nothing at resolve time.
            throw new IllegalArgumentException(
                    "a secondary blast needs both a radius and energy, or neither");
        }
    }

    /**
     * Whether destroying this material proposes a follow-up hit.
     *
     * @return true when both radius and energy are positive
     */
    public boolean detonates() {
        return energy > 0;
    }
}
