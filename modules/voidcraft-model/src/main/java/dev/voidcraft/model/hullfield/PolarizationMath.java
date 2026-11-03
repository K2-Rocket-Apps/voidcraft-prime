package dev.voidcraft.model.hullfield;

import java.util.List;
import java.util.Objects;

/**
 * Hull polarization arithmetic (ADR-0148 D2): how much energy a section can hold, how much a hit takes from it, and
 * how fast it comes back. Pure and engine-agnostic.
 *
 * <p><b>Capacity is shared out by coverage, and capped by cells.</b> An emitter covers some of a ship's exterior
 * hull cells; of those, some lie in each of the six sections. It backs each section with its capacity times the share
 * of its covered cells that lie there. A section's capacity is the sum over the emitters that reach it, but never
 * more than its covered cells times the best per-cell ceiling among them. That ceiling is the stacking cap: once a
 * section is fully backed, another emitter over the same plating adds nothing, so twenty light emitters in one room
 * do not make one face invulnerable.
 *
 * <p><b>Regeneration follows the same shares</b>, scaled by the share of its draw each emitter was served, the
 * crew's power level and the Helm's shields pip, and it stops for a while after a hit and then runs at half rate.
 */
public final class PolarizationMath {

    /** The power levels the Defense console offers, 1 to 4. */
    public static final int MIN_POWER_LEVEL = 1;

    /** The highest power level. */
    public static final int MAX_POWER_LEVEL = 4;

    private PolarizationMath() {
    }

    /**
     * One emitter's reach into one section.
     *
     * @param tuning the emitter's class
     * @param cellsInSection how many of the section's covered cells this emitter covers
     * @param cellsCovered how many exterior cells this emitter covers in all
     * @param servedFraction the share of its draw it was last served, {@code [0, 1]}
     */
    public record EmitterShare(HullFieldTuning tuning, int cellsInSection, int cellsCovered, double servedFraction) {

        public EmitterShare {
            Objects.requireNonNull(tuning, "tuning");
            if (cellsInSection < 0 || cellsCovered < 0 || cellsInSection > cellsCovered) {
                throw new IllegalArgumentException(
                        "an emitter covers " + cellsInSection + " of " + cellsCovered + " cells in a section");
            }
        }

        /** @return the share of this emitter's coverage that lies in the section, {@code [0, 1]} */
        public double share() {
            return cellsCovered == 0 ? 0.0 : (double) cellsInSection / cellsCovered;
        }
    }

    /**
     * The most energy a section can hold.
     *
     * @param shares every emitter that reaches the section
     * @param sectionCoveredCells the section's exterior cells that at least one emitter covers
     * @param modeFactor {@code 1.0} normally, {@code 0.5} in camouflage, {@code 0.0} in a cloak
     * @param powerLevel the crew's power level, 1 to 4
     * @param shieldsPipFactor the Helm's shields pip factor ({@code PowerDistribution.factor}), 0.5 to 2.0
     * @return whole energy units
     */
    public static int sectionCapacity(
            List<EmitterShare> shares, int sectionCoveredCells, double modeFactor, int powerLevel,
            double shieldsPipFactor) {
        Objects.requireNonNull(shares, "shares");
        if (sectionCoveredCells <= 0 || shares.isEmpty()) {
            return 0;
        }
        double backed = 0.0;
        int ceiling = 0;
        for (EmitterShare share : shares) {
            if (share.cellsInSection() == 0) {
                continue;
            }
            backed += share.tuning().capacityEnergy() * share.share();
            ceiling = Math.max(ceiling, share.tuning().perCellCeilingEnergy());
        }
        double capped = Math.min(backed, (double) sectionCoveredCells * ceiling);
        double scaled = capped * clampMode(modeFactor) * powerLevelFactor(powerLevel)
                * pipCapacityFactor(shieldsPipFactor);
        return (int) Math.floor(scaled);
    }

    /**
     * Energy a section restores this tick, before the pause after a hit.
     *
     * @param shares every emitter that reaches the section
     * @param powerLevel the crew's power level, 1 to 4
     * @param shieldsPipFactor the Helm's shields pip factor, 0.5 to 2.0
     * @param heatFactor 1.0 below an emitter's warning heat, 0.5 at or above it
     * @return energy per tick, as a fraction so small rates still accumulate
     */
    public static double sectionRegenPerTick(
            List<EmitterShare> shares, int powerLevel, double shieldsPipFactor, double heatFactor) {
        Objects.requireNonNull(shares, "shares");
        double regen = 0.0;
        for (EmitterShare share : shares) {
            regen += share.tuning().regenPerTick() * share.share() * clamp01(share.servedFraction());
        }
        return regen * powerLevelFactor(powerLevel) * clampPip(shieldsPipFactor) * clamp01(heatFactor);
    }

    /**
     * The regeneration multiplier a section runs at, given how long ago it was last hit.
     *
     * @param ticksSinceHit ticks since the section last absorbed a hit; a large value when never
     * @param tuning the best class covering the section, whose pause applies
     * @return 0 during the pause, 0.5 during the half-rate window, 1 after
     */
    public static double regenWindow(long ticksSinceHit, HullFieldTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (ticksSinceHit < tuning.regenPauseTicks()) {
            return 0.0;
        }
        if (ticksSinceHit < (long) tuning.regenPauseTicks() + tuning.regenHalfRateTicks()) {
            return 0.5;
        }
        return 1.0;
    }

    /**
     * One tick of charge.
     *
     * @param charge the section's charge
     * @param capacity its capacity this tick
     * @param regen energy it restores this tick, after the hit window
     * @return the next charge, in {@code [0, capacity]}
     */
    public static double regenStep(double charge, int capacity, double regen) {
        if (capacity <= 0) {
            return 0.0;
        }
        double next = Math.max(0.0, charge) + Math.max(0.0, regen);
        return Math.min(capacity, next);
    }

    /**
     * What a section takes from a hit that reached the hull.
     *
     * @param charge the section's charge
     * @param incoming energy that got past the shields
     * @return energy absorbed, at most both
     */
    public static int absorb(double charge, int incoming) {
        if (incoming <= 0 || charge <= 0.0) {
            return 0;
        }
        return (int) Math.min(incoming, Math.floor(charge));
    }

    /**
     * The capacity multiplier of a power level: 0.55, 0.70, 0.85, 1.00.
     *
     * @param powerLevel 1 to 4; values outside are pinned
     * @return the multiplier
     */
    public static double powerLevelFactor(int powerLevel) {
        int level = Math.max(MIN_POWER_LEVEL, Math.min(MAX_POWER_LEVEL, powerLevel));
        return 0.40 + 0.15 * level;
    }

    /**
     * What a section's charge reads as on the wire and on the hull: four coarse bands, so an outsider learns only
     * what the shimmer shows (ADR-0148 D9).
     *
     * @param charge the charge
     * @param capacity the capacity
     * @return the band
     */
    public static HullFieldBand bandOf(double charge, int capacity) {
        if (capacity <= 0 || charge < 1.0) {
            return HullFieldBand.DEPLETED;
        }
        double fraction = charge / capacity;
        if (fraction > 2.0 / 3.0) {
            return HullFieldBand.STRONG;
        }
        if (fraction > 1.0 / 3.0) {
            return HullFieldBand.FAIR;
        }
        return HullFieldBand.LOW;
    }

    /**
     * What an emitter draws this tick.
     *
     * @param tuning its class
     * @param energised whether polarization is on and it covers anything
     * @param restoring whether any section it covers is below capacity and outside its pause
     * @param powerLevel the crew's power level, 1 to 4
     * @return watts
     */
    public static int polarizationWatts(HullFieldTuning tuning, boolean energised, boolean restoring, int powerLevel) {
        Objects.requireNonNull(tuning, "tuning");
        if (!energised) {
            return 0;
        }
        int watts = tuning.holdWatts();
        if (restoring) {
            watts += (int) Math.ceil(tuning.regenWatts() * powerLevelFactor(powerLevel));
        }
        return watts;
    }

    private static double pipCapacityFactor(double pip) {
        return 0.5 + 0.5 * clampPip(pip);
    }

    private static double clampPip(double pip) {
        if (!Double.isFinite(pip)) {
            return 1.0;
        }
        return Math.max(0.5, Math.min(2.0, pip));
    }

    private static double clampMode(double modeFactor) {
        if (!Double.isFinite(modeFactor)) {
            return 0.0;
        }
        return clamp01(modeFactor);
    }

    private static double clamp01(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
