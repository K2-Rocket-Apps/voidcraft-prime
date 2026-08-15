package dev.voidcraft.model.propulsion;

import java.util.Objects;

/**
 * One actuator that survived feasibility reduction, with the limit the solver may command up to.
 *
 * <p>The effective limit is the rated maximum scaled by health and power:
 * {@code max × health × power}. Health and power are kept as fields rather than folded away so a
 * diagnostic can say <i>why</i> a thruster that is rated for 50 kN was only allowed 20 — the
 * issue requires each actuator contribution to be explainable, and a single collapsed number
 * cannot be.
 *
 * @param descriptor the placement-derived geometry
 * @param healthFraction the health scale that was applied, in (0, 1]
 * @param powerFraction the power scale that was applied, in (0, 1]
 * @param effectiveMaxThrustNewtons the solver's per-actuator bound; positive and finite
 */
public record FeasibleActuator(
        ActuatorDescriptor descriptor,
        double healthFraction,
        double powerFraction,
        double effectiveMaxThrustNewtons) {

    public FeasibleActuator {
        Objects.requireNonNull(descriptor, "descriptor");
        if (!Double.isFinite(healthFraction) || healthFraction <= 0.0 || healthFraction > 1.0) {
            throw new IllegalArgumentException(
                    "a feasible actuator's health fraction must be in (0, 1], got " + healthFraction);
        }
        if (!Double.isFinite(powerFraction) || powerFraction <= 0.0 || powerFraction > 1.0) {
            throw new IllegalArgumentException(
                    "a feasible actuator's power fraction must be in (0, 1], got " + powerFraction);
        }
        if (!Double.isFinite(effectiveMaxThrustNewtons) || effectiveMaxThrustNewtons <= 0.0) {
            throw new IllegalArgumentException(
                    "effective max thrust must be positive and finite, got " + effectiveMaxThrustNewtons);
        }
        double expected = descriptor.maxThrustNewtons() * healthFraction * powerFraction;
        if (Math.abs(effectiveMaxThrustNewtons - expected) > 1e-9 * Math.max(1.0, expected)) {
            throw new IllegalArgumentException(
                    "effective max thrust " + effectiveMaxThrustNewtons
                            + " does not equal rated × health × power = " + expected);
        }
    }

    /**
     * The reduced actuator, with the effective limit computed here so it cannot disagree.
     *
     * @param descriptor the geometry
     * @param healthFraction the health scale, in (0, 1]
     * @param powerFraction the power scale, in (0, 1]
     * @return the feasible actuator
     */
    public static FeasibleActuator of(
            ActuatorDescriptor descriptor, double healthFraction, double powerFraction) {
        Objects.requireNonNull(descriptor, "descriptor");
        return new FeasibleActuator(
                descriptor,
                healthFraction,
                powerFraction,
                descriptor.maxThrustNewtons() * healthFraction * powerFraction);
    }
}
