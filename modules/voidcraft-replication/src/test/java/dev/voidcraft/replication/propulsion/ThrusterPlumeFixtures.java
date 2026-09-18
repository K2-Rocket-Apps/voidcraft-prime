package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Committed propulsion solutions to project, built without a running server. */
final class ThrusterPlumeFixtures {

    static final ShipKey SHIP = new ShipKey(7L);
    static final double RATED_NEWTONS = 50_000.0;

    private ThrusterPlumeFixtures() {
    }

    /** One actuator's committed state for a tick. */
    record Actuator(
            long key,
            ActuatorClass actuatorClass,
            ModelPoint position,
            ModelVector thrustDirection,
            double healthFraction,
            double powerFraction,
            double throttle) {

        static Actuator engine(long key, double x, double throttle) {
            return new Actuator(
                    key, ActuatorClass.MAIN_ENGINE, new ModelPoint(x, 0.0, -8.0),
                    new ModelVector(0.0, 0.0, 1.0), 1.0, 1.0, throttle);
        }

        Actuator withThrottle(double newThrottle) {
            return new Actuator(
                    key, actuatorClass, position, thrustDirection, healthFraction, powerFraction,
                    newThrottle);
        }

        Actuator degraded(double health, double power) {
            return new Actuator(
                    key, actuatorClass, position, thrustDirection, health, power, throttle);
        }

        double appliedNewtons() {
            return RATED_NEWTONS * healthFraction * powerFraction * throttle;
        }
    }

    static PropulsionSolution solution(List<Actuator> actuators) {
        return solution(actuators, Map.of());
    }

    static PropulsionSolution solution(
            List<Actuator> actuators, Map<Long, ActuatorExclusionReason> exclusions) {
        List<FeasibleActuator> feasible = new ArrayList<>();
        List<ActuatorCommand> commands = new ArrayList<>();
        for (Actuator actuator : sortedByKey(actuators)) {
            ComponentKey key = new ComponentKey(actuator.key());
            ActuatorDescriptor descriptor = ActuatorDescriptor.of(
                    key,
                    actuator.actuatorClass(),
                    actuator.position(),
                    actuator.thrustDirection(),
                    RATED_NEWTONS,
                    Optional.empty());
            feasible.add(FeasibleActuator.of(
                    descriptor, actuator.healthFraction(), actuator.powerFraction()));
            commands.add(new ActuatorCommand(
                    key,
                    actuator.throttle(),
                    actuator.thrustDirection().scaled(
                            RATED_NEWTONS * actuator.healthFraction() * actuator.powerFraction()
                                    * actuator.throttle()),
                    Wrench.ZERO));
        }
        Map<ComponentKey, ActuatorExclusionReason> excluded = new LinkedHashMap<>();
        exclusions.forEach((key, reason) -> excluded.put(new ComponentKey(key), reason));
        return new PropulsionSolution(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                new TickStamp(1L),
                AccelerationRequest.ZERO,
                Wrench.ZERO,
                new ActuatorFeasibility(feasible, excluded),
                new AllocationResult(
                        Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, commands, 1,
                        AllocationOutcome.ACHIEVED),
                new ActuatorGeneration(1L));
    }

    private static List<Actuator> sortedByKey(List<Actuator> actuators) {
        List<Actuator> ordered = new ArrayList<>(actuators);
        ordered.sort((left, right) -> Long.compare(left.key(), right.key()));
        return ordered;
    }
}
