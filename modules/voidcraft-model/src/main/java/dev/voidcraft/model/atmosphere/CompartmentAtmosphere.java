package dev.voidcraft.model.atmosphere;

import java.util.Locale;
import java.util.Objects;

/**
 * The whole of one compartment's gas: two molar amounts at ADR-0034 D1's fixed temperature.
 *
 * <p>Nothing here is intensive. Pressure and oxygen fraction are derived on demand from an amount
 * and a volume, and are never stored, because conservation, split/merge redistribution, and
 * vacuum-loss accounting are all statements about an extensive quantity — storing the extensive one
 * makes them exact additions rather than volume-weighted reconstructions. It also means a
 * compartment whose volume changes under it, the ordinary result of a hull edit, keeps its gas and
 * changes its pressure, which is the physically right answer and costs nothing to get.
 *
 * <p>Two species, not one and not three. One cannot answer "is this room breathable", which is the
 * entire point of an oxygen system; a third has no consumer, because fire chemistry, respiration
 * detail, and CFD are all Issue #29 non-goals and each is what a third species would feed.
 *
 * @param oxygenMoles breathable oxygen, finite and not negative
 * @param inertMoles everything else in the mix, finite and not negative
 */
public record CompartmentAtmosphere(double oxygenMoles, double inertMoles) {

    /** An evacuated compartment. Also what the exterior is, for flow purposes. */
    public static final CompartmentAtmosphere VACUUM = new CompartmentAtmosphere(0.0, 0.0);

    public CompartmentAtmosphere {
        requireAmount(oxygenMoles, "oxygen");
        requireAmount(inertMoles, "inert");
    }

    /**
     * A mix at a given total amount and oxygen fraction.
     *
     * @param totalMoles the total amount, finite and not negative
     * @param oxygenFraction the oxygen share, in {@code [0, 1]}
     * @return the mix
     */
    public static CompartmentAtmosphere of(double totalMoles, double oxygenFraction) {
        requireAmount(totalMoles, "total");
        if (!Double.isFinite(oxygenFraction) || oxygenFraction < 0.0 || oxygenFraction > 1.0) {
            throw new IllegalArgumentException(
                    "oxygen fraction must be in [0, 1], got " + oxygenFraction);
        }
        double oxygen = totalMoles * oxygenFraction;
        return new CompartmentAtmosphere(oxygen, totalMoles - oxygen);
    }

    /** The total amount of substance in the compartment, in moles. */
    public double totalMoles() {
        return oxygenMoles + inertMoles;
    }

    /** Whether the compartment holds no gas at all. */
    public boolean isEmpty() {
        return totalMoles() <= 0.0;
    }

    /**
     * The breathable share of the mix.
     *
     * @return the fraction in {@code [0, 1]}, or zero for an evacuated compartment — an empty room
     *     has no oxygen fraction rather than a division by zero
     */
    public double oxygenFraction() {
        double total = totalMoles();
        return total <= 0.0 ? 0.0 : oxygenMoles / total;
    }

    /**
     * Pressure from the ideal gas law at ADR-0034 D1's fixed temperature.
     *
     * @param volumeCells the compartment's volume in cells, positive; one cell is one cubic metre
     * @param tuning the gas constant and temperature
     * @return the pressure in pascals
     */
    public double pressurePascals(int volumeCells, AtmosphereTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (volumeCells <= 0) {
            throw new IllegalArgumentException(
                    "volume must be positive, got " + volumeCells);
        }
        return totalMoles() * tuning.molarPressurePerCubicMetre() / volumeCells;
    }

    /**
     * This mix with more gas in it.
     *
     * @param oxygen oxygen to add, not negative
     * @param inert inert gas to add, not negative
     * @return the richer mix, or {@code this} when nothing is added
     */
    public CompartmentAtmosphere plus(double oxygen, double inert) {
        requireAmount(oxygen, "added oxygen");
        requireAmount(inert, "added inert");
        if (oxygen == 0.0 && inert == 0.0) {
            return this;
        }
        return new CompartmentAtmosphere(oxygenMoles + oxygen, inertMoles + inert);
    }

    /**
     * This mix with an amount removed at the current composition.
     *
     * <p>Gas leaving a room carries the room's own mix, which is what makes a venting compartment
     * lose oxygen and inert gas in the ratio it actually holds rather than in some nominal one.
     *
     * @param moles the amount to remove, not negative; more than is present leaves vacuum
     * @return the thinner mix
     */
    public CompartmentAtmosphere withdraw(double moles) {
        requireAmount(moles, "withdrawn");
        double total = totalMoles();
        if (moles == 0.0 || total <= 0.0) {
            return total <= 0.0 ? VACUUM : this;
        }
        if (moles >= total) {
            return VACUUM;
        }
        double keep = 1.0 - moles / total;
        return new CompartmentAtmosphere(oxygenMoles * keep, inertMoles * keep);
    }

    /**
     * This mix with inert gas alone removed: what a life-support scrubber does.
     *
     * @param moles the inert amount to remove, not negative; more than is present leaves none
     * @return the scrubbed mix
     */
    public CompartmentAtmosphere withdrawInert(double moles) {
        requireAmount(moles, "scrubbed");
        if (moles == 0.0 || inertMoles <= 0.0) {
            return this;
        }
        return new CompartmentAtmosphere(oxygenMoles, Math.max(0.0, inertMoles - moles));
    }

    @Override
    public String toString() {
        return String.format(
                Locale.ROOT, "atmosphere[o=%.4f mol, inert=%.4f mol]", oxygenMoles, inertMoles);
    }

    private static void requireAmount(double moles, String what) {
        if (!Double.isFinite(moles) || moles < 0.0 || (moles == 0.0 && 1.0 / moles < 0.0)) {
            // Negative zero is refused with the rest: it compares equal to zero but prints as
            // "-0.0" and survives serialization, so a record that holds one reads as corrupt to
            // every human who looks at it while every assertion about it passes.
            throw new IllegalArgumentException(
                    what + " moles must be finite and not negative, got " + moles);
        }
    }
}
