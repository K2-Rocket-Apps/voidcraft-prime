package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.AlignmentConstraint;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A lift engine that pushes down is carried for {@code voidcraft:space}, where nothing else stops a climb. Under
 * gravity it is held back, by name, so a hull flies in the overworld exactly as she did before she carried one.
 */
class GravityHeldLiftEngineTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ModelVector DOWN = new ModelVector(0, -1, 0);

    private static FeasibleActuator actuator(long key, ActuatorClass type, ModelVector push,
            Optional<AlignmentConstraint> alignment) {
        return FeasibleActuator.of(ActuatorDescriptor.of(new ComponentKey(key), type, new ModelPoint(0, 0, 0), push,
                2_500_000.0, alignment), 1.0, 1.0);
    }

    private static ActuatorFeasibility set() {
        return new ActuatorFeasibility(List.of(
                actuator(1, ActuatorClass.MAIN_ENGINE, UP, Optional.empty()),
                actuator(2, ActuatorClass.MAIN_ENGINE, DOWN, Optional.empty()),
                actuator(3, ActuatorClass.MANEUVERING_THRUSTER, DOWN, Optional.empty()),
                actuator(4, ActuatorClass.MAIN_ENGINE, DOWN,
                        Optional.of(AlignmentConstraint.along(DOWN, Math.toRadians(15.0))))),
                Map.of(new ComponentKey(9), ActuatorExclusionReason.POWER_STARVED));
    }

    private static ShipFrame levelIn(DimensionKey dimension) {
        return new ShipFrame(dimension, new ModelPoint(0, 0, 0), new WorldPoint(0, 100, 0), Rotation.IDENTITY, 1.0);
    }

    @Test
    @DisplayName("under gravity the down-pushing lift engine is held, by name; nothing else changes")
    void heldUnderGravity() {
        ActuatorFeasibility held = PropulsionSystem.heldInGravity(set(),
                levelIn(new DimensionKey("minecraft", "overworld")));
        assertEquals(List.of(1L, 3L, 4L), held.feasible().stream().map(a -> a.descriptor().key().value()).toList(),
                "the keel engine, the down thruster and a down-facing main engine stay: only a lift engine is held");
        assertEquals(ActuatorExclusionReason.GRAVITY_HELD, held.exclusions().get(new ComponentKey(2)));
        assertEquals(ActuatorExclusionReason.POWER_STARVED, held.exclusions().get(new ComponentKey(9)),
                "the reduction's own exclusions are kept");
        assertEquals(List.of(2L, 9L), held.exclusions().keySet().stream().map(ComponentKey::value).toList(),
                "in key order");
    }

    @Test
    @DisplayName("in space it fires: the set is returned as reduced")
    void firesInSpace() {
        ActuatorFeasibility reduced = set();
        assertSame(reduced, PropulsionSystem.heldInGravity(reduced, levelIn(DimensionGravity.SPACE)));
    }
}
