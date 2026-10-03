package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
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
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * She flies on every axis, as the game's own allocator would fly her: her actuators are authored from
 * her emitted blocks by the production thruster rules ({@link CoscoComponents}), sampled exactly as
 * {@code PropulsionSystem} samples them, and handed to {@link ControlAllocator} at its production sweep
 * cap with her Valkyrien Skies mass, centre of mass and moment of inertia computed from her own blocks.
 *
 * <p>Each translation is asked for with her weight held up and no turn, and passes only when the
 * allocator delivers it with the turn it leaves behind under a hundredth of her rotation target; each
 * rotation is asked for with her weight held up and no push. The targets are the brief's: at least
 * 1.2 g of lift balanced about her centre of mass, 1 m/s² fore and aft, 0.5 m/s² to either side and
 * down on thrust alone, and 0.005 rad/s² about every axis.
 */
class CoscoPropulsionTest {

    private static final double G = 9.81;
    private static final double ROTATION_TARGET = 0.005;

    private static final class Ship {
        final double mass;
        final ModelPoint com;
        final double[] inertia = new double[3];
        final List<ActuatorSample> samples = new ArrayList<>();

        Ship(HullProfile profile) {
            CoscoRaster raster = CoscoRaster.of(profile);
            mass = raster.hull.massKg();
            double[] c = raster.hull.centreOfMass();
            com = new ModelPoint(c[0], c[1], c[2]);
            for (int x = raster.minX; x <= raster.maxX(); x++) {
                for (int y = raster.minY; y <= raster.maxY(); y++) {
                    for (int z = raster.minZ; z <= raster.maxZ(); z++) {
                        CoscoBlocks.Block block = raster.at(x, y, z);
                        if (block == null) {
                            continue;
                        }
                        double dx = x + 0.5 - c[0];
                        double dy = y + 0.5 - c[1];
                        double dz = z + 0.5 - c[2];
                        inertia[0] += block.massKg() * (dy * dy + dz * dz);
                        inertia[1] += block.massKg() * (dx * dx + dz * dz);
                        inertia[2] += block.massKg() * (dx * dx + dy * dy);
                    }
                }
            }
            long key = 1;
            for (CoscoComponents.Found f : CoscoComponents.discover(raster)) {
                if (!ThrusterTypes.isActuatorType(f.component().typeId())) {
                    continue;
                }
                ThrusterExtension ext = (ThrusterExtension) f.component().extension().orElseThrow();
                ActuatorClass actuatorClass = ext.typeId().equals(ThrusterTypes.MANEUVERING_THRUSTER)
                        ? ActuatorClass.MANEUVERING_THRUSTER : ActuatorClass.MAIN_ENGINE;
                // Served power, as her grid serves every actuator (CoscoPowerTest).
                samples.add(new ActuatorSample(ActuatorDescriptor.of(new ComponentKey(key++), actuatorClass,
                        f.component().placement().modelCentre(), f.component().placement().forward(),
                        ext.maxThrustNewtons(), ext.alignment()), ComponentOperatingState.OPERATIONAL, 1.0,
                        ActuatorControlState.ENABLED, 1.0));
            }
        }

        /** Whether the allocator delivers a maneuver on top of a held force, leaving no turn to speak of. */
        boolean translates(ModelVector held, ModelVector maneuver) {
            AllocationResult r = solve(held, maneuver, ModelVector.ZERO);
            double demand = held.plus(maneuver).length();
            double parasitic = r.residual().torqueNewtonMetres().length();
            double allowed = 0.01 * ROTATION_TARGET * Math.min(inertia[0], Math.min(inertia[1], inertia[2]));
            return r.residual().forceNewtons().length() <= 0.02 * Math.max(demand, 1.0) && parasitic <= allowed;
        }

        /** Whether the allocator delivers a torque while holding a force, pushing her nowhere else. */
        boolean rotates(ModelVector held, ModelVector torque) {
            AllocationResult r = solve(held, ModelVector.ZERO, torque);
            return r.residual().torqueNewtonMetres().length() <= 0.02 * torque.length()
                    && r.residual().forceNewtons().length() <= 0.01 * Math.max(held.length(), mass);
        }

        private AllocationResult solve(ModelVector held, ModelVector maneuver, ModelVector torque) {
            ActuatorFeasibility feasibility = ActuatorFeasibility.reduce(samples, maneuver);
            return ControlAllocator.allocate(new Wrench(held.plus(maneuver), torque), feasibility, com,
                    AllocationSettings.scaledTo(feasibility.feasible(), com));
        }

        /** The largest multiple of {@code unit} that {@code test} accepts, by bisection. */
        double largest(java.util.function.DoublePredicate test, double high) {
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
    }

    /** The largest acceleration, in metres per second squared, the bisections search up to. */
    private static final double CEILING = 40.0;

    private static final java.util.Map<HullProfile, Ship> SHIPS = new java.util.EnumMap<>(HullProfile.class);

    private static synchronized Ship ship(HullProfile profile) {
        return SHIPS.computeIfAbsent(profile, Ship::new);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void sheHoversAtOnePointTwoGeesBalancedOverHerCentreOfMass(HullProfile profile) {
        Ship s = ship(profile);
        double g = s.largest(k -> s.translates(ModelVector.ZERO, new ModelVector(0, k * s.mass * G, 0)), 5.0);
        System.out.println(profile + " FLIGHT balanced lift " + g + " g");
        assertTrue(g >= 1.2, "balanced lift " + g + " g");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void sheAcceleratesForeAftAndToEitherSideWhileHovering(HullProfile profile) {
        Ship s = ship(profile);
        ModelVector weight = new ModelVector(0, s.mass * G, 0);
        // The search ceiling is above what either hull delivers, so the figure printed is the allocator's, not the
        // ceiling (the Tempest's fore acceleration was once read as exactly 10.0, the old ceiling).
        double fore = s.largest(a -> s.translates(weight, new ModelVector(0, 0, s.mass * a)), CEILING);
        double aft = s.largest(a -> s.translates(weight, new ModelVector(0, 0, -s.mass * a)), CEILING);
        double port = s.largest(a -> s.translates(weight, new ModelVector(s.mass * a, 0, 0)), CEILING);
        double starboard = s.largest(a -> s.translates(weight, new ModelVector(-s.mass * a, 0, 0)), CEILING);
        String got = "fore " + fore + ", aft " + aft + ", port " + port + ", starboard " + starboard + " m/s^2";
        System.out.println(profile + " FLIGHT " + got);
        assertTrue(fore >= 1.0 && aft >= 1.0, got);
        assertTrue(port >= 0.5 && starboard >= 0.5, got);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herDorsalEnginesPushHerDownOnThrustAlone(HullProfile profile) {
        Ship s = ship(profile);
        double down = s.largest(a -> s.translates(ModelVector.ZERO, new ModelVector(0, -s.mass * a, 0)), CEILING);
        System.out.println(profile + " FLIGHT down " + down + " m/s^2");
        assertTrue(down >= 0.5, "down " + down + " m/s^2 without gravity's help");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void sheTurnsAboutEveryAxisWhileHovering(HullProfile profile) {
        Ship s = ship(profile);
        ModelVector weight = new ModelVector(0, s.mass * G, 0);
        ModelVector[] axes = {new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelVector(0, 0, 1)};
        String[] names = {"pitch", "yaw", "roll"};
        StringBuilder got = new StringBuilder();
        boolean all = true;
        for (int i = 0; i < 3; i++) {
            int axis = i;
            double alpha = s.largest(a -> s.rotates(weight, axes[axis].scaled(a * s.inertia[axis])), 0.5);
            got.append(names[i]).append(' ').append(alpha).append(" rad/s^2; ");
            all &= alpha >= ROTATION_TARGET;
        }
        System.out.println(profile + " FLIGHT " + got);
        assertTrue(all, got.toString());
    }
}
