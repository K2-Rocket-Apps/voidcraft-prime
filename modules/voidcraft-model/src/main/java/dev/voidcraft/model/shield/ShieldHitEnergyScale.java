package dev.voidcraft.model.shield;

/**
 * How hard a shield hit was, as presentation reads it: the energy a face absorbed, put on a
 * logarithmic scale from 0 to 1 that spreads the game's real weapons out.
 *
 * <p>The game's weapons span more than three decades of energy, from a handheld phaser's few EU to a
 * strategic spinal's 96,000, so a linear scale would put every beam, phaser and flak hit at the
 * bottom. On this scale each doubling of absorbed energy adds the same step:
 * {@code log(E / FLOOR) / log(FULL / FLOOR)}, clamped. {@value #FLOOR_ENERGY} EU and below is 0
 * (every handheld setting, which a ship's field barely notices) and {@value #FULL_ENERGY} EU and
 * above is 1 (a supercapital spinal's 36,000 is 0.985). Between them, for example: a class-1 beam
 * pulse (150) 0.22, a standard beam (250) 0.29, a missile (800) 0.46, a torpedo (2,000) 0.58, a
 * capital spinal (12,000) 0.83; ADR-0063's 2026-12-28 amendment lists every weapon and class.
 *
 * <p>Presentation only: no damage or shield arithmetic reads it. The energy is what the face
 * absorbed, so it can never exceed the charge the face held when it was struck.
 */
public final class ShieldHitEnergyScale {

    /** The absorbed energy, in EU, at and below which a hit reads as 0. */
    public static final int FLOOR_ENERGY = 30;

    /** The absorbed energy, in EU, at and above which a hit reads as 1. */
    public static final int FULL_ENERGY = 40_000;

    private static final double LOG_SPAN = Math.log((double) FULL_ENERGY / FLOOR_ENERGY);

    private ShieldHitEnergyScale() {
    }

    /**
     * How hard a hit that absorbed this much energy reads.
     *
     * @param absorbedEnergy the energy the face absorbed, EU; negative or not a number reads as 0
     * @return the hit's strength, {@code [0, 1]}
     */
    public static double of(double absorbedEnergy) {
        if (Double.isNaN(absorbedEnergy) || absorbedEnergy <= FLOOR_ENERGY) {
            return 0.0;
        }
        if (absorbedEnergy >= FULL_ENERGY) {
            return 1.0;
        }
        return Math.max(0.0, Math.min(1.0, Math.log(absorbedEnergy / FLOOR_ENERGY) / LOG_SPAN));
    }
}
