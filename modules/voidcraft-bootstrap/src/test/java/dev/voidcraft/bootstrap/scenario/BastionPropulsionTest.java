package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.ControlAllocator;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.DoublePredicate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The USS Bastion flies as the game's own allocator would fly her: actuators authored from her real blueprint by
 * the production thruster rules, handed to {@link ControlAllocator} with her mass (Voidcraft blocks 1,000 kg,
 * vanilla 2,500 kg) and centre of mass. Mirrors {@code CoscoPropulsionTest}.
 */
class BastionPropulsionTest {

    private static final double G = 9.81;
    private static final double ROTATION_TARGET = 0.005;
    private static double mass;
    private static ModelPoint com;
    private static final double[] inertia = new double[3];
    private static final List<ActuatorSample> samples = new ArrayList<>();

    static double massOf(dev.voidcraft.model.block.BlockTypeId type) {
        return "voidcraft".equals(type.namespace()) ? 1_000.0 : 2_500.0;
    }

    @BeforeAll
    static void authorHer() {
        Map<BlockCell, Blueprint.Placement> blocks = BastionHull.build().ship.blocks();
        double sx = 0, sy = 0, sz = 0;
        for (var e : blocks.entrySet()) {
            double m = massOf(e.getValue().type());
            mass += m;
            sx += m * (e.getKey().x() + 0.5);
            sy += m * (e.getKey().y() + 0.5);
            sz += m * (e.getKey().z() + 0.5);
        }
        com = new ModelPoint(sx / mass, sy / mass, sz / mass);
        for (var e : blocks.entrySet()) {
            double m = massOf(e.getValue().type());
            double dx = e.getKey().x() + 0.5 - com.x();
            double dy = e.getKey().y() + 0.5 - com.y();
            double dz = e.getKey().z() + 0.5 - com.z();
            inertia[0] += m * (dy * dy + dz * dz);
            inertia[1] += m * (dx * dx + dz * dz);
            inertia[2] += m * (dx * dx + dy * dy);
        }
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        ThrusterDiscoveryRules.registerInto(catalog);
        long key = 1;
        for (var e : blocks.entrySet()) {
            var rule = catalog.find(e.getValue().type());
            if (rule.isEmpty()) {
                continue;
            }
            var found = rule.get().rule().discover(new BlockSample(e.getKey(), e.getValue().type(), true,
                    e.getValue().facing()));
            if (found.isEmpty() || !ThrusterTypes.isActuatorType(found.get().typeId())) {
                continue;
            }
            ThrusterExtension ext = (ThrusterExtension) found.get().extension().orElseThrow();
            ActuatorClass cls = ext.typeId().equals(ThrusterTypes.MANEUVERING_THRUSTER)
                    ? ActuatorClass.MANEUVERING_THRUSTER : ActuatorClass.MAIN_ENGINE;
            samples.add(new ActuatorSample(ActuatorDescriptor.of(new ComponentKey(key++), cls,
                    found.get().placement().modelCentre(), found.get().placement().forward(),
                    ext.maxThrustNewtons(), ext.alignment()), ComponentOperatingState.OPERATIONAL, 1.0,
                    ActuatorControlState.ENABLED, 1.0));
        }
        System.out.println("BASTION mass " + mass + " kg, com " + com + ", actuators " + samples.size());
    }

    private static AllocationResult solve(ModelVector held, ModelVector maneuver, ModelVector torque) {
        ActuatorFeasibility feasibility = ActuatorFeasibility.reduce(samples, maneuver);
        return ControlAllocator.allocate(new Wrench(held.plus(maneuver), torque), feasibility, com,
                AllocationSettings.scaledTo(feasibility.feasible(), com));
    }

    private static boolean translates(ModelVector held, ModelVector maneuver) {
        AllocationResult r = solve(held, maneuver, ModelVector.ZERO);
        double demand = held.plus(maneuver).length();
        double parasitic = r.residual().torqueNewtonMetres().length();
        double allowed = 0.01 * ROTATION_TARGET * Math.min(inertia[0], Math.min(inertia[1], inertia[2]));
        return r.residual().forceNewtons().length() <= 0.02 * Math.max(demand, 1.0) && parasitic <= allowed;
    }

    private static double largest(DoublePredicate test, double high) {
        double lo = 0;
        double hi = high;
        for (int i = 0; i < 20; i++) {
            double mid = (lo + hi) / 2;
            if (test.test(mid)) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    @Test
    void sheHoversBalancedOverHerCentreOfMass() {
        double g = largest(k -> translates(ModelVector.ZERO, new ModelVector(0, k * mass * G, 0)), 5.0);
        System.out.println("BASTION FLIGHT balanced lift " + g + " g");
        assertTrue(g >= 1.2, "balanced lift " + g + " g");
    }

    @Test
    void sheAcceleratesForeAndAftWhileHovering() {
        ModelVector weight = new ModelVector(0, mass * G, 0);
        double fore = largest(a -> translates(weight, new ModelVector(0, 0, mass * a)), 40);
        double aft = largest(a -> translates(weight, new ModelVector(0, 0, -mass * a)), 40);
        System.out.println("BASTION FLIGHT fore " + fore + " aft " + aft);
        assertTrue(fore >= 1.0 && aft >= 1.0, "fore " + fore + " aft " + aft);
    }
}
