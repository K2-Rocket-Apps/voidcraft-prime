package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.ControlAllocator;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * HelmManeuvers arms HOVER on every console key, ALL_STOP included, on the promise that "a hull
 * with nothing that pushes up is unaffected". Support is kept only for an actuator within 45 degrees
 * of the support direction, so a hull with only a main engine, sitting 10 degrees nose-up, is not
 * asked to burn it at All Stop. Found by independent review on this branch.
 */
class PitchedHoverTest {

    @Test
    void allStopOnAPitchedHullWithNoLiftCommandsNoThrust() {
        double mass = 1000.0;
        double pitch = Math.toRadians(10.0);
        // World up expressed on ship axes for a hull pitched 10 degrees nose-up (bow +Z raised).
        ModelVector support = new ModelVector(0, 10.0 * Math.cos(pitch), 10.0 * Math.sin(pitch));
        ModelPoint com = new ModelPoint(0, 0, 0);
        ActuatorFeasibility feasibility = new ActuatorFeasibility(List.of(FeasibleActuator.of(
                ActuatorDescriptor.of(new ComponentKey(1), ActuatorClass.MAIN_ENGINE, new ModelPoint(0, 0, -10),
                        new ModelVector(0, 0, 1), 20_000.0, Optional.empty()), 1.0, 1.0)), Map.of());

        boolean kept = PropulsionSystem.canSupport(feasibility, support);
        Wrench demand = new Wrench(kept ? support.scaled(mass) : ModelVector.ZERO, ModelVector.ZERO);
        AllocationResult result = ControlAllocator.allocateAttitudeFirst(demand, feasibility, com,
                AllocationSettings.scaledTo(feasibility.feasible(), com));

        System.out.println("support kept=" + kept + " achieved=" + result.achieved().forceNewtons());
        assertFalse(kept, "support kept for a hull with no lift, because it is pitched");
        assertEquals(0.0, result.achieved().forceNewtons().z(), 1e-6, "ALL_STOP burned the main engine");
    }
}
