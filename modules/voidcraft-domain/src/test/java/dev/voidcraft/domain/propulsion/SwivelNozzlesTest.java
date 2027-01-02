package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.SwivelFlight;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.ControlAllocator;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The prototype Endeavour's ten swivel engines, flown as one rigid body through the nozzles and the allocator. */
class SwivelNozzlesTest {

    private static final double MASS = 2_516_000.0;
    private static final double THRUST = ThrusterRatings.maxThrustNewtons(
            ThrusterRatings.Family.SWIVEL_ENGINE, ComponentGrade.STANDARD);
    private static final double TICK = 0.05;
    private static final ModelPoint CENTRE = new ModelPoint(0.5, 3.0, 3.6);
    private static final MassProperties BODY = new MassProperties(MASS, CENTRE);
    private static final InertiaTensor INERTIA = new InertiaTensor(3.4e8, 0, 0, 0, 4.0e8, 0, 0, 0, 1.2e8);

    private final SwivelNozzles nozzles = new SwivelNozzles();
    private final List<ActuatorSample> engines = new ArrayList<>();
    private final Set<ComponentKey> swivels = new HashSet<>();
    private WorldVector velocity = WorldVector.ZERO;
    private WorldVector spin = WorldVector.ZERO;
    private Rotation attitude = Rotation.IDENTITY;
    private AllocationResult last;
    private List<ActuatorSample> pointed = List.of();

    SwivelNozzlesTest() {
        for (int side : new int[] {-1, 1}) {
            engine(new ModelPoint(side * 3 + 0.5, 1.5, -16.5), new ModelVector(0, 0, 1));
            engine(new ModelPoint(side * 6 + 0.5, 4.5, -16.5), new ModelVector(0, 0, 1));
            engine(new ModelPoint(side * 7 + 0.5, 2.5, 19.5), new ModelVector(-side, 0, 0));
            engine(new ModelPoint(side * 9 + 0.5, 2.5, 13.5), new ModelVector(-side, 0, 0));
            engine(new ModelPoint(side * 9 + 0.5, 2.5, -11.5), new ModelVector(-side, 0, 0));
        }
    }

    private void engine(ModelPoint at, ModelVector mount) {
        ComponentKey key = new ComponentKey(engines.size() + 1);
        swivels.add(key);
        engines.add(new ActuatorSample(ActuatorDescriptor.of(key, ActuatorClass.MAIN_ENGINE, at, mount, THRUST,
                Optional.empty()), ComponentOperatingState.OPERATIONAL, 1.0, ActuatorControlState.ENABLED, 1.0));
    }

    private ShipKinematics seen() {
        ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(new DimensionKey("voidcraft", "space"), CENTRE, new WorldPoint(0, 0, 0),
                attitude, 1.0);
        return new ShipKinematics(ship, frame, BODY, INERTIA, velocity, spin, new TickStamp(1), 1L);
    }

    /** One tick: the law asks, the nozzles turn, the allocator sets the throttles, the hull answers. */
    private void tick(ModelVector stick, ModelVector turn) {
        HelmIntent intent = new HelmIntent(stick, turn, Optional.empty(), Optional.empty(), 1.0,
                new AssistFlags(false, false, false, false, true, true, true), false, HelmIntent.Handling.FIGHTER);
        ShipKinematics now = seen();
        AccelerationRequest asked = SwivelFlight.demand(intent, now, 1.0, way -> engines.stream().mapToDouble(e -> {
            double into = Math.min(0, e.descriptor().thrustDirection().dot(way));
            return THRUST * Math.sqrt(1 - into * into);
        }).sum() / MASS);
        Wrench demand = asked.demandedWrench(BODY, INERTIA);
        pointed = nozzles.turned(engines, swivels, ActuatorFeasibility.reduce(engines, asked.maneuverForce(BODY)),
                demand, CENTRE);
        ActuatorFeasibility feasible = ActuatorFeasibility.reduce(pointed, asked.maneuverForce(BODY));
        last = ControlAllocator.allocateAttitudeFirst(demand, feasible, CENTRE,
                SwivelNozzles.settings(AllocationSettings.scaledTo(feasible.feasible(), CENTRE)));
        ModelVector push = last.achieved().forceNewtons().scaled(TICK / MASS);
        ModelVector twist = last.achieved().torqueNewtonMetres();
        velocity = velocity.plus(now.frame().toWorld(push));
        spin = spin.plus(now.frame().toWorld(new ModelVector(twist.x() / 3.4e8 * TICK, twist.y() / 4.0e8 * TICK,
                twist.z() / 1.2e8 * TICK)));
        double rate = spin.length();
        if (rate > 1.0e-12) {
            attitude = after(Rotation.ofAxisAngle(spin.x() / rate, spin.y() / rate, spin.z() / rate, rate * TICK),
                    attitude);
        }
    }

    private static Rotation after(Rotation a, Rotation b) {
        return Rotation.normalized(a.w() * b.x() + a.x() * b.w() + a.y() * b.z() - a.z() * b.y(),
                a.w() * b.y() - a.x() * b.z() + a.y() * b.w() + a.z() * b.x(),
                a.w() * b.z() + a.x() * b.y() - a.y() * b.x() + a.z() * b.w(),
                a.w() * b.w() - a.x() * b.x() - a.y() * b.y() - a.z() * b.z());
    }

    private ModelVector through() {
        return seen().frame().toModel(velocity);
    }

    private ModelVector turning() {
        return seen().frame().toModel(spin);
    }

    private void report(String what) {
        System.out.printf("%s: through %s turning %s%n", what, through(), turning());
    }

    @Test
    void sheAcceleratesAheadAndStopsAgain() {
        for (int i = 0; i < 100; i++) {
            tick(new ModelVector(0, 0, 1), ModelVector.ZERO);
        }
        report("ahead 5 s");
        for (int i = 0; i < 300; i++) {
            tick(ModelVector.ZERO, ModelVector.ZERO);
        }
        report("stopped 15 s");
        assertTrue(velocity.length() < 1.0, "she stops: " + velocity);
    }

    @Test
    void aTurnTakesHerCourseWithIt() {
        for (int i = 0; i < 120; i++) {
            tick(new ModelVector(0, 0, 1), ModelVector.ZERO);
        }
        double before = through().length();
        for (int i = 0; i < 52; i++) {
            tick(new ModelVector(0, 0, 1), new ModelVector(0, 1, 0));
            if (i % 10 == 0) {
                report("turn " + i);
            }
        }
        for (int i = 0; i < 300; i++) {
            tick(new ModelVector(0, 0, 1), ModelVector.ZERO);
            if (i % 20 == 0) {
                report("after " + i);
            }
        }
        ModelVector slide = through();
        assertTrue(slide.z() > before * 0.6, "she keeps way on her: " + slide);
        assertTrue(Math.hypot(slide.x(), slide.y()) < 4.0, "and the slide is gone: " + slide);
    }

    @Test
    void sheMovesSidewaysWithoutTurning() {
        for (int i = 0; i < 80; i++) {
            tick(new ModelVector(1, 0, 0), ModelVector.ZERO);
        }
        report("side 4 s");
        assertTrue(through().x() > 6.0, "sideways: " + through());
        assertTrue(spin.length() < 0.05, "without turning: " + spin);
    }

    /** Real thrust from real engines: with half of them shot off she is slower away, and still straight. */
    @Test
    void halfHerEnginesPushHalfAsHard() {
        for (int i = 0; i < 60; i++) {
            tick(new ModelVector(0, 0, 1), ModelVector.ZERO);
        }
        double whole = through().z();
        velocity = WorldVector.ZERO;
        // One of each pair at the stern, and the forward pods.
        List<ComponentKey> lost = List.of(new ComponentKey(1), new ComponentKey(6), new ComponentKey(3),
                new ComponentKey(8), new ComponentKey(2));
        engines.removeIf(engine -> lost.contains(engine.descriptor().key()));
        swivels.removeAll(lost);
        for (int i = 0; i < 60; i++) {
            tick(new ModelVector(0, 0, 1), ModelVector.ZERO);
        }
        report("half her engines, 3 s");
        assertTrue(through().z() < 0.65 * whole, through() + " against " + whole);
        assertTrue(through().z() > 0.3 * whole, through() + " against " + whole);
        assertTrue(spin.length() < 0.1, "and she does not tumble: " + spin);
    }

    @Test
    void sheTurnsAtHerRateOnEveryAxis() {
        for (ModelVector axis : List.of(new ModelVector(1, 0, 0), new ModelVector(0, 1, 0),
                new ModelVector(0, 0, 1))) {
            spin = WorldVector.ZERO;
            for (int i = 0; i < 50; i++) {
                tick(ModelVector.ZERO, axis);
            }
            report("turn " + axis);
            assertEquals(SwivelFlight.turnRate(MASS), turning().dot(axis), 0.06);
        }
    }
}
