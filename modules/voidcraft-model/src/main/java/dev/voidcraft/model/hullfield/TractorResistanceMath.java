package dev.voidcraft.model.hullfield;

import java.util.Objects;

/**
 * How much of a tractor beam's force a polarized hull takes off, and what that costs it (ADR-0148 D6).
 *
 * <p>The resisted share is the hull's class maximum ({@link HullFieldTuning#tractorResistanceMaxPermille()}) times
 * how full the struck section is, times the crew's power level. It is never all of it: even a full capital hull
 * leaves a third of the force through, and {@link #HARD_CAP} pins any misconfiguration. Resisting costs the section
 * {@link #ENERGY_PER_MEGANEWTON_TICK} energy per meganewton resisted per tick and heats the emitters, so a strong beam
 * held on a hull drains it until the beam wins.
 */
public final class TractorResistanceMath {

    /** No hull ever takes off more than this share of a beam, whatever its tuning says. */
    public static final double HARD_CAP = 0.9;

    /** Charge a section spends per meganewton of force it resists, per tick. */
    public static final double ENERGY_PER_MEGANEWTON_TICK = 2.0;

    /** Heat an emitter gains per meganewton it resists, per tick. */
    public static final double HEAT_PER_MEGANEWTON_TICK = 1.0;

    private TractorResistanceMath() {
    }

    /**
     * The share of a beam's force the hull takes off.
     *
     * @param tuning the best class covering the attachment
     * @param chargeFraction the struck section's charge over its capacity, {@code [0, 1]}
     * @param powerLevel the crew's power level, 1 to 4
     * @return a share in {@code [0, HARD_CAP]}
     */
    public static double resistance(HullFieldTuning tuning, double chargeFraction, int powerLevel) {
        Objects.requireNonNull(tuning, "tuning");
        double charge = Double.isFinite(chargeFraction) ? Math.max(0.0, Math.min(1.0, chargeFraction)) : 0.0;
        double level = PolarizationMath.powerLevelFactor(powerLevel);
        double share = tuning.tractorResistanceMaxPermille() / 1000.0 * charge * level;
        return Math.max(0.0, Math.min(HARD_CAP, share));
    }

    /**
     * Charge spent resisting this tick.
     *
     * @param resistedNewtons the force the hull took off, newtons
     * @return energy
     */
    public static double drain(double resistedNewtons) {
        if (!Double.isFinite(resistedNewtons) || resistedNewtons <= 0.0) {
            return 0.0;
        }
        return resistedNewtons / 1.0e6 * ENERGY_PER_MEGANEWTON_TICK;
    }

    /**
     * Heat an emitter gains resisting this tick.
     *
     * @param resistedNewtons the force its section took off, newtons
     * @return whole heat units
     */
    public static int heat(double resistedNewtons) {
        if (!Double.isFinite(resistedNewtons) || resistedNewtons <= 0.0) {
            return 0;
        }
        return (int) Math.ceil(resistedNewtons / 1.0e6 * HEAT_PER_MEGANEWTON_TICK);
    }
}
