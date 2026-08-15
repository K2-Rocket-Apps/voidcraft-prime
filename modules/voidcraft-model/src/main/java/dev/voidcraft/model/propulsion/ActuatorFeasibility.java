package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The actuator set the solver is allowed to see, and the named reason for every removal.
 *
 * <p>The issue's invariant is that health, power, and alignment reduce the feasible set
 * <i>before</i> solving — the solver never learns an infeasible actuator existed, so no submitted
 * force can trace to one. The feasible list is sorted by {@link ComponentKey} so the allocator's
 * sweep order — and therefore its output — is a function of the set, not of map iteration order.
 *
 * @param feasible the survivors in ascending key order, each with its effective limit
 * @param exclusions the removed actuators and the first check that removed each, in key order
 */
public record ActuatorFeasibility(
        List<FeasibleActuator> feasible, Map<ComponentKey, ActuatorExclusionReason> exclusions) {

    public ActuatorFeasibility {
        Objects.requireNonNull(feasible, "feasible");
        Objects.requireNonNull(exclusions, "exclusions");
        feasible = List.copyOf(feasible);
        for (int i = 1; i < feasible.size(); i++) {
            if (feasible.get(i - 1).descriptor().key().value()
                    >= feasible.get(i).descriptor().key().value()) {
                throw new IllegalArgumentException(
                        "feasible actuators must be strictly ordered by component key");
            }
        }
        // Not Map.copyOf: that returns a salted-iteration map, and the whole point of this field
        // is that a capped diagnostic truncates the same exclusions in the same order every run.
        exclusions = Collections.unmodifiableMap(new LinkedHashMap<>(exclusions));
    }

    /** An empty set: a ship with no actuators at all. */
    public static final ActuatorFeasibility EMPTY = new ActuatorFeasibility(List.of(), Map.of());

    /**
     * Reduces sampled actuators to the feasible set, in the documented order.
     *
     * <p>The order is: destruction, then non-terminal inoperative state, then control state
     * (disabled before heat lockout), then power starvation, then alignment. The first failing
     * check names the exclusion. Survivors are scaled by health and power — a degraded or
     * partially powered actuator contributes less authority rather than vanishing, which is what
     * makes losing half a thruster bank feel like losing half a thruster bank.
     *
     * <p>Alignment is evaluated against the demanded linear force: an actuator with an
     * {@link AlignmentConstraint} is admitted only when {@link AlignmentConstraint#admits} accepts
     * the demand. Deterministic: the output is a pure function of the samples and the demand.
     *
     * @param samples the committed per-actuator state for this tick, in any order
     * @param demandedForce the demanded net linear force on ship axes, for alignment admission
     * @return the reduced set, feasible actuators sorted by component key
     */
    public static ActuatorFeasibility reduce(List<ActuatorSample> samples, ModelVector demandedForce) {
        Objects.requireNonNull(samples, "samples");
        Objects.requireNonNull(demandedForce, "demandedForce");
        List<ActuatorSample> ordered = new ArrayList<>(samples);
        ordered.sort(Comparator.comparingLong(sample -> sample.descriptor().key().value()));
        List<FeasibleActuator> feasible = new ArrayList<>(ordered.size());
        Map<ComponentKey, ActuatorExclusionReason> exclusions = new LinkedHashMap<>();
        ComponentKey previous = null;
        for (ActuatorSample sample : ordered) {
            ComponentKey key = sample.descriptor().key();
            // The list is sorted, so a duplicate key is adjacent to its twin.
            if (key.equals(previous)) {
                throw new IllegalArgumentException("duplicate actuator sample for " + key);
            }
            previous = key;
            ActuatorExclusionReason reason = exclusionFor(sample, demandedForce);
            if (reason != null) {
                exclusions.put(key, reason);
                continue;
            }
            feasible.add(FeasibleActuator.of(
                    sample.descriptor(), sample.healthFraction(), sample.powerFraction()));
        }
        return new ActuatorFeasibility(feasible, exclusions);
    }

    private static ActuatorExclusionReason exclusionFor(ActuatorSample sample, ModelVector demandedForce) {
        if (sample.operatingState() == ComponentOperatingState.DESTROYED) {
            return ActuatorExclusionReason.DESTROYED;
        }
        if (sample.operatingState() == ComponentOperatingState.INOPERATIVE) {
            return ActuatorExclusionReason.INOPERATIVE;
        }
        if (sample.controlState() == ActuatorControlState.DISABLED) {
            return ActuatorExclusionReason.DISABLED;
        }
        if (sample.controlState() == ActuatorControlState.HEAT_LOCKED) {
            return ActuatorExclusionReason.HEAT_LOCKED;
        }
        if (sample.powerFraction() == 0.0) {
            return ActuatorExclusionReason.POWER_STARVED;
        }
        if (sample.descriptor().alignment().isPresent()
                && !sample.descriptor().alignment().get().admits(demandedForce)) {
            return ActuatorExclusionReason.ALIGNMENT_EXCLUDED;
        }
        return null;
    }
}
