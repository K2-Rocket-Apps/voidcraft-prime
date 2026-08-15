package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The propulsion value types validate their invariants at construction. */
class PropulsionValueTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);

    @Test
    @DisplayName("a descriptor refuses a non-unit direction; the factory normalises deliberately")
    void descriptorDirectionRules() {
        assertThrows(IllegalArgumentException.class, () -> new ActuatorDescriptor(
                new ComponentKey(1),
                ActuatorClass.MANEUVERING_THRUSTER,
                ModelPoint.ORIGIN,
                new ModelVector(0, 0, 2),
                100.0,
                Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> ActuatorDescriptor.of(
                new ComponentKey(1),
                ActuatorClass.MANEUVERING_THRUSTER,
                ModelPoint.ORIGIN,
                ModelVector.ZERO,
                100.0,
                Optional.empty()));
        ActuatorDescriptor normalised = ActuatorDescriptor.of(
                new ComponentKey(1),
                ActuatorClass.MANEUVERING_THRUSTER,
                ModelPoint.ORIGIN,
                new ModelVector(0, 0, 4),
                100.0,
                Optional.empty());
        assertEquals(1.0, normalised.thrustDirection().length(), 1e-12);
    }

    @Test
    @DisplayName("a descriptor refuses a non-positive or non-finite rating")
    void descriptorThrustRules() {
        assertThrows(IllegalArgumentException.class, () -> ActuatorDescriptor.of(
                new ComponentKey(1), ActuatorClass.MAIN_ENGINE, ModelPoint.ORIGIN, PLUS_Z,
                0.0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> ActuatorDescriptor.of(
                new ComponentKey(1), ActuatorClass.MAIN_ENGINE, ModelPoint.ORIGIN, PLUS_Z,
                -5.0, Optional.empty()));
    }

    @Test
    @DisplayName("an alignment constraint validates its axis and half-angle")
    void alignmentConstraintRules() {
        assertThrows(IllegalArgumentException.class,
                () -> new AlignmentConstraint(new ModelVector(0, 0, 2), 0.5));
        assertThrows(IllegalArgumentException.class,
                () -> AlignmentConstraint.along(PLUS_Z, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> AlignmentConstraint.along(PLUS_Z, Math.PI + 0.1));
        assertThrows(IllegalArgumentException.class,
                () -> AlignmentConstraint.along(ModelVector.ZERO, 0.5));
    }

    @Test
    @DisplayName("samples and feasible actuators refuse fractions outside [0, 1]")
    void fractionRules() {
        ActuatorDescriptor descriptor = ActuatorDescriptor.of(
                new ComponentKey(1), ActuatorClass.MANEUVERING_THRUSTER, ModelPoint.ORIGIN, PLUS_Z,
                100.0, Optional.empty());
        assertThrows(IllegalArgumentException.class,
                () -> FeasibleActuator.of(descriptor, 0.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> FeasibleActuator.of(descriptor, 1.0, 1.5));
        assertThrows(IllegalArgumentException.class, () -> new FeasibleActuator(
                descriptor, 1.0, 1.0, 55.0));
        assertEquals(50.0, FeasibleActuator.of(descriptor, 0.5, 1.0).effectiveMaxThrustNewtons(), 1e-12);
    }

    @Test
    @DisplayName("a feasibility set refuses an unsorted or duplicated feasible list")
    void feasibilityOrderRules() {
        FeasibleActuator first = FeasibleActuator.of(
                ActuatorDescriptor.of(new ComponentKey(2), ActuatorClass.MANEUVERING_THRUSTER,
                        ModelPoint.ORIGIN, PLUS_Z, 100.0, Optional.empty()),
                1.0, 1.0);
        FeasibleActuator second = FeasibleActuator.of(
                ActuatorDescriptor.of(new ComponentKey(1), ActuatorClass.MANEUVERING_THRUSTER,
                        ModelPoint.ORIGIN, PLUS_Z, 100.0, Optional.empty()),
                1.0, 1.0);
        assertThrows(IllegalArgumentException.class,
                () -> new ActuatorFeasibility(List.of(first, second), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new ActuatorFeasibility(List.of(first, first), Map.of()));
    }

    @Test
    @DisplayName("commands and settings validate their bounds")
    void commandAndSettingsRules() {
        assertThrows(IllegalArgumentException.class, () -> new ActuatorCommand(
                new ComponentKey(1), 1.5, ModelVector.ZERO, Wrench.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new AllocationSettings(0, 1e-12, 1e-6, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new AllocationSettings(65, 1e-12, 1e-6, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new AllocationSettings(8, -1.0, 1e-6, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new AllocationSettings(8, 0.0, 0.0, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new AllocationSettings(8, 0.0, 1e-6, 0.0, 1.0));
        assertTrue(new ActuatorCommand(new ComponentKey(1), 1.0, ModelVector.ZERO, Wrench.ZERO)
                .saturated());
    }

    @Test
    @DisplayName("a sample with zero health must be destroyed or inoperative, as the record rule says")
    void zeroHealthNeedsATerminalState() {
        ActuatorDescriptor descriptor = ActuatorDescriptor.of(
                new ComponentKey(1), ActuatorClass.MANEUVERING_THRUSTER, ModelPoint.ORIGIN, PLUS_Z,
                100.0, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> new ActuatorSample(
                descriptor, ComponentOperatingState.OPERATIONAL,
                0.0, ActuatorControlState.ENABLED, 1.0));
        // The terminal states accept it, so reduction can still name the exclusion.
        new ActuatorSample(
                descriptor, ComponentOperatingState.DESTROYED,
                0.0, ActuatorControlState.ENABLED, 1.0);
    }

    @Test
    @DisplayName("an acceleration request converts to zero demand only when it is zero")
    void zeroRequestIsZero() {
        assertTrue(AccelerationRequest.ZERO.isZero());
        assertTrue(!new AccelerationRequest(PLUS_Z, ModelVector.ZERO).isZero());
    }
}
