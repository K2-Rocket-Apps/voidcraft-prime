package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentOperatingState;
import java.util.Objects;

/**
 * One actuator's geometry and condition, as sampled from committed component state for one tick.
 *
 * <p>This is the input to feasibility reduction: everything the reduction may consult, and nothing
 * else. Health arrives as a fraction rather than as {@code ComponentHealth} because the reduction
 * scales by it and does not own the integer convention; the operating state arrives whole because
 * the reduction's first two checks are stated against its constants.
 *
 * @param descriptor the placement-derived geometry
 * @param operatingState the component system's committed operating state
 * @param healthFraction remaining integrity over maximum, in [0, 1]
 * @param controlState whether the actuator may currently be commanded
 * @param powerFraction the fraction of demanded power currently available, in [0, 1]
 */
public record ActuatorSample(
        ActuatorDescriptor descriptor,
        ComponentOperatingState operatingState,
        double healthFraction,
        ActuatorControlState controlState,
        double powerFraction) {

    public ActuatorSample {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(operatingState, "operatingState");
        Objects.requireNonNull(controlState, "controlState");
        requireFraction(healthFraction, "health fraction");
        requireFraction(powerFraction, "power fraction");
        // ComponentRecord.requireConsistent already forbids a live state with no integrity; a
        // review found that without restating the rule here, a model-level caller honouring the
        // documented [0, 1] domain got an exception from the middle of feasibility reduction
        // instead of a refusal at construction, where a caller defect belongs.
        if (healthFraction == 0.0
                && operatingState != ComponentOperatingState.DESTROYED
                && operatingState != ComponentOperatingState.INOPERATIVE) {
            throw new IllegalArgumentException(
                    "zero health requires DESTROYED or INOPERATIVE, got " + operatingState);
        }
    }

    private static void requireFraction(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
            throw new IllegalArgumentException(name + " must be in [0, 1], got " + value);
        }
    }
}
