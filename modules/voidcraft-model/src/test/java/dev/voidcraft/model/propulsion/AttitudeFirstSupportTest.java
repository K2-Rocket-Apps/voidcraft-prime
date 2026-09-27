package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Attitude-first allocation gives up maneuver force before weight support: support is feed-forward
 * with nothing downstream to correct it, so shedding it sank a hovering hull for as long as a key
 * was held. Found by independent review on this branch.
 */
class AttitudeFirstSupportTest {

    private static final ModelPoint COM = new ModelPoint(0, 0, 0);

    private static FeasibleActuator actuator(long key, ActuatorClass cls, ModelPoint at, ModelVector dir,
            double thrust) {
        return FeasibleActuator.of(ActuatorDescriptor.of(new ComponentKey(key), cls, at, dir, thrust,
                Optional.empty()), 1.0, 1.0);
    }

    @Test
    void forwardBurnWithWeightSupportKeepsCarryingTheWeight() {
        double weight = 1000.0;
        ModelVector up = new ModelVector(0, 1, 0);
        // A lift pair fore and aft of the centre of mass (1.1 W together) and one main engine
        // mounted 3 m below the centre of mass at the stern (1 W), whose pitch the lift pair can
        // only partly trim.
        ActuatorFeasibility feasibility = new ActuatorFeasibility(List.of(
                actuator(1, ActuatorClass.MAIN_ENGINE, new ModelPoint(0, 0, 10), up, 0.55 * weight),
                actuator(2, ActuatorClass.MAIN_ENGINE, new ModelPoint(0, 0, -10), up, 0.55 * weight),
                actuator(3, ActuatorClass.MAIN_ENGINE, new ModelPoint(0, -3, -20), new ModelVector(0, 0, 1),
                        weight)), java.util.Map.of());
        // FORWARD at the console: 2 W of forward demand plus 1 W of support (hover assist).
        Wrench demand = new Wrench(new ModelVector(0, weight, 2 * weight), ModelVector.ZERO);
        AllocationSettings settings = AllocationSettings.scaledTo(feasibility.feasible(), COM);

        AllocationResult plain = ControlAllocator.allocate(demand, feasibility, COM, settings);
        AllocationResult held = ControlAllocator.allocateAttitudeFirst(
                demand, new ModelVector(0, weight, 0), feasibility, COM, settings);
        String report = "plain " + plain.achieved() + " / attitude-first " + held.achieved();
        // Holding attitude AND the weight is possible: main engine at 1/3, lift pair 0.76/1.0.
        assertTrue(held.achieved().forceNewtons().y() >= 0.95 * weight,
                "attitude-first carried only " + held.achieved().forceNewtons().y() + " N of a "
                        + weight + " N weight: " + report);
        assertTrue(held.achieved().torqueNewtonMetres().length() <= 0.01 * weight * 20,
                "and holds attitude doing it: " + report);
        assertTrue(held.achieved().forceNewtons().z() > 0.0, "and still pushes forward: " + report);
    }
}
