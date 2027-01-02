package dev.voidcraft.domain.propulsion;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.SwivelAim;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where one ship's swivel nozzles point (ADR-0197): turned a step toward where {@link SwivelAim} wants them each tick,
 * and back to rest when they have had nothing to push for a while. Not saved: a loaded ship's nozzles start at rest.
 */
final class SwivelNozzles {

    /** How far a nozzle turns in a tick: 160 degrees a second. */
    static final double TURN_RADIANS = Math.toRadians(8.0);
    /** A nozzle this near to where it should be stays where it is, so a steady burn does not tremble. */
    static final double STILL_RADIANS = Math.toRadians(1.0);
    /** Ticks without work before a nozzle goes back to rest. */
    static final int IDLE_TICKS = 30;
    /** What a resting nozzle pushes along: ahead. */
    static final ModelVector AHEAD = new ModelVector(0.0, 0.0, 1.0);

    private static final int SWEEPS = 64;
    private static final double CONVERGED = 1.0e-5;
    private static final double TORQUE_WEIGHT = 4.0;

    private final Map<ComponentKey, Nozzle> nozzles = new HashMap<>();

    private static final class Nozzle {
        private ModelVector points;
        private ModelVector push = ModelVector.ZERO;
        private int idle;

        private Nozzle(ModelVector points) {
            this.points = points;
        }

        private void turn(ModelVector mount) {
            ModelVector wanted;
            if (SwivelAim.worthTurning(push)) {
                idle = 0;
                wanted = unit(push);
            } else if (++idle > IDLE_TICKS) {
                wanted = rest(mount);
            } else {
                return;
            }
            if (!still(points, wanted)) {
                points = SwivelAim.turnToward(points, wanted, mount, TURN_RADIANS);
            }
        }
    }

    /**
     * How a ship with swivel engines is allocated. Many strong engines all turned one way need more sweeps than
     * {@link AllocationSettings#STANDARD_MAX_SWEEPS} to balance: short of it the torque is left over, and the
     * allocator gives up two thirds of the push to hold her straight.
     */
    static AllocationSettings settings(AllocationSettings standard) {
        return new AllocationSettings(SWEEPS, CONVERGED, standard.residualTolerance(), standard.forceScaleNewtons(),
                standard.torqueScaleNewtonMetres() / TORQUE_WEIGHT);
    }

    /** What a resting nozzle pushes along: ahead, or straight off a mount that faces ahead. */
    static ModelVector rest(ModelVector mount) {
        return AHEAD.dot(mount) < 0.0 ? mount : AHEAD;
    }

    /**
     * Turns the nozzles for one tick and answers the ship's engines with each swivel engine pushing where it points.
     *
     * @param samples the ship's engines, each swivel engine pushing straight off its mount
     * @param swivels which of them are swivel engines
     * @param feasibility which engines can push this tick
     * @param demand what is asked of them
     * @param centreOfMass what arms are taken about
     * @return the same engines, in the same order
     */
    List<ActuatorSample> turned(List<ActuatorSample> samples, Set<ComponentKey> swivels,
            ActuatorFeasibility feasibility, Wrench demand, ModelPoint centreOfMass) {
        nozzles.keySet().retainAll(swivels);
        Map<ComponentKey, ModelVector> mounts = new HashMap<>();
        Map<ComponentKey, ModelVector> last = new HashMap<>();
        for (ActuatorSample sample : samples) {
            ComponentKey key = sample.descriptor().key();
            if (swivels.contains(key)) {
                ModelVector mount = sample.descriptor().thrustDirection();
                mounts.put(key, mount);
                last.put(key, nozzles.computeIfAbsent(key, k -> new Nozzle(rest(mount))).push);
            }
        }
        // Aimed as if the swivel engines were all she had, so they join in every push; the allocator shares it out.
        List<FeasibleActuator> engines = feasibility.feasible().stream()
                .filter(engine -> mounts.containsKey(engine.descriptor().key())).toList();
        Map<ComponentKey, ModelVector> pushes = SwivelAim.solve(demand, engines, mounts, last, centreOfMass,
                AllocationSettings.scaledTo(engines, centreOfMass));
        List<ActuatorSample> turned = new ArrayList<>(samples.size());
        for (ActuatorSample sample : samples) {
            ActuatorDescriptor engine = sample.descriptor();
            ModelVector mount = mounts.get(engine.key());
            if (mount == null) {
                turned.add(sample);
                continue;
            }
            Nozzle nozzle = nozzles.get(engine.key());
            // An engine that is shot up, shut off or unpowered is not in the answer: its nozzle stays as it was.
            ModelVector push = pushes.get(engine.key());
            nozzle.push = push == null ? ModelVector.ZERO : push;
            if (push != null) {
                nozzle.turn(mount);
            }
            turned.add(new ActuatorSample(ActuatorDescriptor.of(engine.key(), engine.actuatorClass(),
                    engine.applicationInModel(), nozzle.points, engine.maxThrustNewtons(), engine.alignment()),
                    sample.operatingState(), sample.healthFraction(), sample.controlState(), sample.powerFraction()));
        }
        return List.copyOf(turned);
    }

    private static boolean still(ModelVector a, ModelVector b) {
        return a.dot(b) >= Math.cos(STILL_RADIANS);
    }

    private static ModelVector unit(ModelVector of) {
        return of.scaled(1.0 / of.length());
    }
}
