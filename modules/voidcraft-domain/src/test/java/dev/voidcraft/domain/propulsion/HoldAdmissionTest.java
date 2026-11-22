package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * In space the Helm's hold, carried as support, admits a main engine whose cone points along it: the USS Tempest's
 * dorsal main engines are her only down thrust, and with the hold judged by nothing she climbed on at 9.8 m/s
 * through All Stop and Down, live.
 */
class HoldAdmissionTest {

    private static final ModelVector DOWN = new ModelVector(0, -1, 0);
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private static ActuatorSample mainEngine(long key, ModelVector push) {
        return new ActuatorSample(ActuatorDescriptor.of(new ComponentKey(key), ActuatorClass.MAIN_ENGINE,
                new ModelPoint(0, 0, 0), push, 40_000_000.0, Optional.of(AlignmentConstraint.along(push,
                        Math.toRadians(15.0)))), ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED,
                1.0);
    }

    private static final List<ActuatorSample> SAMPLES = List.of(mainEngine(1, FORWARD), mainEngine(2, DOWN));

    private static ShipFrame levelIn(DimensionKey dimension) {
        return new ShipFrame(dimension, new ModelPoint(0, 0, 0), new WorldPoint(0, 100, 0), Rotation.IDENTITY, 1.0);
    }

    @Test
    @DisplayName("in space, with no maneuver, a hold pushing down admits the dorsal main engine")
    void theHoldAdmitsTheDorsalMains() {
        ModelVector hold = DOWN.scaled(5.0);
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(SAMPLES, ModelVector.ZERO);
        assertEquals(2, reduced.exclusions().size(), "with no maneuver the cones admit nothing");

        ActuatorFeasibility admitted = PropulsionSystem.admittedForTheHold(reduced, SAMPLES, hold,
                levelIn(DimensionGravity.SPACE));
        assertEquals(List.of(2L), admitted.feasible().stream().map(a -> a.descriptor().key().value()).toList());
        assertEquals(ActuatorExclusionReason.ALIGNMENT_EXCLUDED, admitted.exclusions().get(new ComponentKey(1)),
                "the forward main engine is still outside the hold's direction");
    }

    @Test
    @DisplayName("Forward keeps its own admission, and the hold adds the dorsal engine beside it")
    void forwardIsUnaffected() {
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(SAMPLES, FORWARD.scaled(1.0e6));
        ActuatorFeasibility admitted = PropulsionSystem.admittedForTheHold(reduced, SAMPLES, DOWN.scaled(2.0),
                levelIn(DimensionGravity.SPACE));
        assertEquals(List.of(1L, 2L), admitted.feasible().stream().map(a -> a.descriptor().key().value()).toList(),
                "in key order");
        assertEquals(0, admitted.exclusions().size());
    }

    @Test
    @DisplayName("a hull at rest does not light her dorsal mains on the noise in her velocity")
    void aHoldBelowTheThresholdAdmitsNothing() {
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(SAMPLES, ModelVector.ZERO);
        assertSame(reduced, PropulsionSystem.admittedForTheHold(reduced, SAMPLES,
                DOWN.scaled(0.5 * PropulsionSystem.HOLD_ADMISSION_METRES_PER_SECOND_SQUARED),
                levelIn(DimensionGravity.SPACE)));
    }

    @Test
    @DisplayName("under gravity a support that carries her weight admits nothing new")
    void nothingChangesUnderGravity() {
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(SAMPLES, ModelVector.ZERO);
        assertSame(reduced, PropulsionSystem.admittedForTheHold(reduced, SAMPLES, DOWN.scaled(-10.0),
                levelIn(new DimensionKey("minecraft", "overworld"))));
    }

    @Test
    @DisplayName("ADR-0064 Amendment 1: under gravity a support that points down admits the engines that push down")
    void aDownwardSupportUnderGravityAdmitsTheDorsalMains() {
        ActuatorFeasibility reduced = ActuatorFeasibility.reduce(SAMPLES, ModelVector.ZERO);
        ActuatorFeasibility admitted = PropulsionSystem.admittedForTheHold(reduced, SAMPLES, DOWN.scaled(5.0),
                levelIn(new DimensionKey("minecraft", "overworld")));
        assertEquals(List.of(new ComponentKey(2)), admitted.feasible().stream()
                .map(actuator -> actuator.descriptor().key()).toList(), "the downward main brakes her climb");
        assertEquals(1, admitted.exclusions().size(), "the forward main is still outside its cone");
    }
}
