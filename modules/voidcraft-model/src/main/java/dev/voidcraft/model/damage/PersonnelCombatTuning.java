package dev.voidcraft.model.damage;

/**
 * How weapon energy meets a living body (ADR-0149). One table for every energy weapon, ship-mounted or handheld.
 *
 * <p>{@link #HP_PER_EU} turns the energy a body absorbs into health lost before armour, so a handheld rifle and a
 * capital phaser array are on one scale: a light phaser array's 120 EU is 72 HP (lethal to anyone), a rifle's 22 EU
 * at maximum is 13.2 (two shots on an unarmoured player). Vanilla armour, enchantments and effects then apply as they
 * do to any other damage.
 */
public final class PersonnelCombatTuning {

    /** Health lost per EU absorbed, before armour. */
    public static final double HP_PER_EU = 0.6;

    /** A body's stun threshold, as a share of its maximum health. */
    public static final double STUN_THRESHOLD_PER_MAX_HEALTH = 0.6;

    /** Stun dose lost a tick. */
    public static final double STUN_DOSE_DECAY_PER_TICK = 0.05;

    /** Ticks a body stays incapacitated once its dose reaches the threshold. */
    public static final int STUN_TICKS = 60;

    /** Ticks of grogginess (slowed, weakened) after incapacitation. */
    public static final int GROGGY_TICKS = 40;

    /** Ticks after recovery during which no new stun can take hold. */
    public static final int STUN_IMMUNITY_TICKS = 80;

    /** The most bodies one shot may be tested against, nearest first. */
    public static final int MAX_BODIES_PER_SHOT = 16;

    private PersonnelCombatTuning() {
    }

    /**
     * Health lost before armour for an absorbed energy.
     *
     * @param energy absorbed EU, non-negative
     * @return HP
     */
    public static float healthFor(int energy) {
        if (energy < 0) {
            throw new IllegalArgumentException("energy must not be negative");
        }
        return (float) (energy * HP_PER_EU);
    }

    /**
     * The energy needed to take away a pre-armour amount of health, rounded up.
     *
     * @param health pre-armour HP, non-negative
     * @return EU, at least 1 for any positive health
     */
    public static int energyFor(double health) {
        if (!(health >= 0.0) || Double.isInfinite(health)) {
            return Integer.MAX_VALUE;
        }
        double eu = Math.ceil(health / HP_PER_EU - 1.0e-9);
        return eu >= Integer.MAX_VALUE ? Integer.MAX_VALUE : Math.max(health > 0.0 ? 1 : 0, (int) eu);
    }

    /** Round the original projectile once. Prior field payments are already whole EU. */
    public static int remainingProjectileEnergy(double damage, int paidEu) {
        if (paidEu < 0) throw new IllegalArgumentException("Negative field payment");
        return Math.max(0, energyFor(damage) - paidEu);
    }

    /**
     * A body's stun threshold.
     *
     * @param maxHealth its maximum health
     * @return the dose that incapacitates it, at least 1
     */
    public static double stunThreshold(double maxHealth) {
        return Math.max(1.0, maxHealth * STUN_THRESHOLD_PER_MAX_HEALTH);
    }
}
