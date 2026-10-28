package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The reduction order, every exclusion reason's reachability, and the alignment cone boundary.
 */
class ActuatorFeasibilityTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);

    private static ActuatorDescriptor descriptor(long key, Optional<AlignmentConstraint> alignment) {
        return ActuatorDescriptor.of(
                new ComponentKey(key),
                alignment.isPresent() ? ActuatorClass.MAIN_ENGINE : ActuatorClass.MANEUVERING_THRUSTER,
                new ModelPoint(8, 8, 8),
                PLUS_Z,
                100.0,
                alignment);
    }

    private static ActuatorSample sample(
            long key,
            ComponentOperatingState operating,
            double health,
            ActuatorControlState control,
            double power,
            Optional<AlignmentConstraint> alignment) {
        return new ActuatorSample(descriptor(key, alignment), operating, health, control, power);
    }

    @Test
    @DisplayName("every exclusion reason is reachable, so none is a placeholder")
    void everyReasonReachable() {
        AlignmentConstraint spinal = AlignmentConstraint.along(PLUS_Z, Math.toRadians(15));
        List<ActuatorSample> samples = List.of(
                sample(1, ComponentOperatingState.DESTROYED, 0.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()),
                sample(2, ComponentOperatingState.INOPERATIVE, 0.4, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()),
                sample(3, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.DISABLED, 1.0,
                        Optional.empty()),
                sample(4, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.HEAT_LOCKED, 1.0,
                        Optional.empty()),
                sample(5, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 0.0,
                        Optional.empty()),
                sample(6, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.of(spinal)),
                sample(7, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()));

        // The demand points +X, far outside the spinal +Z cone.
        ActuatorFeasibility reduced =
                ActuatorFeasibility.reduce(samples, new ModelVector(100, 0, 0));

        assertEquals(ActuatorExclusionReason.DESTROYED, reduced.exclusions().get(new ComponentKey(1)));
        assertEquals(ActuatorExclusionReason.INOPERATIVE, reduced.exclusions().get(new ComponentKey(2)));
        assertEquals(ActuatorExclusionReason.DISABLED, reduced.exclusions().get(new ComponentKey(3)));
        assertEquals(ActuatorExclusionReason.HEAT_LOCKED, reduced.exclusions().get(new ComponentKey(4)));
        assertEquals(ActuatorExclusionReason.POWER_STARVED, reduced.exclusions().get(new ComponentKey(5)));
        assertEquals(ActuatorExclusionReason.ALIGNMENT_EXCLUDED,
                reduced.exclusions().get(new ComponentKey(6)));
        assertEquals(1, reduced.feasible().size());
        assertEquals(new ComponentKey(7), reduced.feasible().get(0).descriptor().key());

        Set<ActuatorExclusionReason> seen = EnumSet.copyOf(reduced.exclusions().values());
        // GRAVITY_HELD is the one reason applied after the reduction, by the propulsion system, which knows
        // where the hull is: GravityHeldLiftEngineTest (voidcraft-domain) reaches it.
        assertEquals(EnumSet.complementOf(EnumSet.of(ActuatorExclusionReason.GRAVITY_HELD)), seen,
                "the fixture must exercise every reason the reduction itself names");
    }

    @Test
    @DisplayName("the first failing check names the exclusion: destroyed beats depowered")
    void reductionOrderIsDocumentedOrder() {
        List<ActuatorSample> samples = List.of(
                sample(1, ComponentOperatingState.DESTROYED, 0.0, ActuatorControlState.DISABLED, 0.0,
                        Optional.empty()));
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(samples, PLUS_Z);
        assertEquals(ActuatorExclusionReason.DESTROYED, reduced.exclusions().get(new ComponentKey(1)));
    }

    @Test
    @DisplayName("the alignment cone admits a demand inside it and refuses one outside it")
    void alignmentConeBoundary() {
        AlignmentConstraint cone = AlignmentConstraint.along(PLUS_Z, Math.toRadians(15));
        assertTrue(cone.admits(new ModelVector(0, 0, 50)));
        ModelVector inside = new ModelVector(Math.sin(Math.toRadians(14)), 0, Math.cos(Math.toRadians(14)));
        ModelVector outside = new ModelVector(Math.sin(Math.toRadians(16)), 0, Math.cos(Math.toRadians(16)));
        assertTrue(cone.admits(inside));
        assertTrue(!cone.admits(outside));
        assertTrue(!cone.admits(ModelVector.ZERO), "a pure-torque demand has no direction to admit");
        assertTrue(!cone.admits(new ModelVector(0, 0, -50)), "retrograde is outside a 15-degree cone");
    }

    @Test
    @DisplayName("a constrained engine is excluded for a pure-torque demand, not silently fired")
    void pureTorqueExcludesConstrained() {
        AlignmentConstraint spinal = AlignmentConstraint.along(PLUS_Z, Math.toRadians(15));
        List<ActuatorSample> samples = List.of(
                sample(1, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.of(spinal)));
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(samples, ModelVector.ZERO);
        assertEquals(ActuatorExclusionReason.ALIGNMENT_EXCLUDED,
                reduced.exclusions().get(new ComponentKey(1)));
    }

    @Test
    @DisplayName("duplicate samples for one component are a caller defect")
    void duplicatesAreThrown() {
        List<ActuatorSample> samples = List.of(
                sample(1, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()),
                sample(1, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> ActuatorFeasibility.reduce(samples, PLUS_Z));
    }

    @Test
    @DisplayName("exclusions iterate in key order, so a capped diagnostic truncates reproducibly")
    void exclusionsIterateInKeyOrder() {
        // A review found Map.copyOf silently replacing the documented key order with a salted
        // one; this pins the contract the inspector's truncation depends on.
        List<ActuatorSample> samples = List.of(
                sample(11, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.DISABLED, 1.0,
                        Optional.empty()),
                sample(3, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.DISABLED, 1.0,
                        Optional.empty()),
                sample(7, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.DISABLED, 1.0,
                        Optional.empty()),
                sample(1, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.DISABLED, 1.0,
                        Optional.empty()));
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(samples, PLUS_Z);
        assertEquals(
                List.of(new ComponentKey(1), new ComponentKey(3), new ComponentKey(7),
                        new ComponentKey(11)),
                List.copyOf(reduced.exclusions().keySet()));
    }

    @Test
    @DisplayName("the feasible list is ordered by component key whatever order samples arrive in")
    void feasibleListIsKeyOrdered() {
        List<ActuatorSample> samples = List.of(
                sample(9, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()),
                sample(2, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()),
                sample(5, ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0,
                        Optional.empty()));
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(samples, PLUS_Z);
        assertEquals(
                List.of(new ComponentKey(2), new ComponentKey(5), new ComponentKey(9)),
                reduced.feasible().stream().map(kept -> kept.descriptor().key()).toList());
    }
}
