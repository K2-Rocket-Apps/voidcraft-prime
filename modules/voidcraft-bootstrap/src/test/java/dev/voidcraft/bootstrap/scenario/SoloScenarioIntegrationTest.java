package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario solo} in process (ADR-0130): the Halcyon is built and fitted, her one Conn seat is bound, a seat
 * there flies, designates and fires through the ordinary station pipeline with no other station aboard, and the drone
 * holds its fire until somebody holds her Conn.
 */
class SoloScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000050a1");
    /** The Endeavour's measured mass per block, as {@code EndeavourHelmSupportTest} uses it. */
    private static final double KG_PER_BLOCK = 2_499_300.0 / 2_368;

    private static final class Rig {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new SoloScenario()),
                harness.systems, stage);
        final ScenarioRun run;

        Rig() {
            harness.step(null);
            manager.start("solo", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript());
        }

        String transcript() {
            return String.join("\n", stage.announcements());
        }
    }

    @Test
    void sheIsBuiltWithOneConnSeatAndHerLightCoreRunsUncapped() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ShipKey halcyon = ctx.ship(HalcyonHull.SHIP_NAME).key();
        assertEquals(1, ctx.systems().stations().stationsOf(halcyon, StationRoles.CONN).size(), "one Conn seat");
        for (var role : List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL)) {
            assertTrue(ctx.systems().stations().stationsOf(halcyon, role).isEmpty(), "no " + role + " station");
        }
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        assertEquals(HalcyonHull.PHASERS.size(), read.components(halcyon, WeaponTypes.PHASER_ARRAY).size());
        assertFalse(read.reactors(halcyon).isEmpty(), "her core was discovered");
        rig.harness.runUntil(rig.manager, 200, () -> false);
        read.reactors(halcyon).values().forEach(status ->
                assertEquals(ReactorMode.RUNNING, status.state().mode(), "her light core runs with no cap: " + status));
        // 954 W steady fit + two 96 W phaser chargers + six 2 W shield chargers. The 16 watt-tick
        // light battery cannot cover a sustained shortfall while weapons and shields recover together.
        int capacity = read.reactors(halcyon).values().stream().mapToInt(s -> s.declaredCapacityWatts()).sum();
        assertTrue(capacity >= 1158, "the real plant carries the simultaneous 1158 W combat fit: " + capacity);
        // ADR-0136 (the Lumen computer fit-out): her core in engineering's deck is served. She has no Computer
        // Station: her pilot talks to the computer from the Conn (docs/halcyon.md).
        ShipComputerFit.assertFitted(rig.harness, halcyon, "the Halcyon", 1, 0);
        assertTrue(rig.transcript().contains("Halcyon built: " + HalcyonHullTest.BLOCKS + " blocks"), rig.transcript());
        rig.manager.stop();
    }

    /**
     * Each of her six light emitters serves the face it was placed for. Live, the port and starboard pair stood at
     * belly level well inboard of her wing tips, so ADR-0048's position-derived association put both on her VENTRAL
     * face: the flanks reported no emitter and she raised SHIELD FAULT x2.
     */
    @Test
    void everyShieldFaceHasAnEmitterServingIt() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ShipKey halcyon = ctx.ship(HalcyonHull.SHIP_NAME).key();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        rig.harness.runUntil(rig.manager, 40, () -> false);
        var bank = read.shields(halcyon).orElseThrow();
        List<String> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.regions().get(region);
            int emitters = state == null ? 0 : state.emitters().size();
            if (emitters != 1) {
                faces.add(region + " has " + emitters + " emitters");
            }
        }
        rig.manager.stop();
        assertTrue(faces.isEmpty(), "one emitter on each face:\n  " + String.join("\n  ", faces));
    }

    @Test
    void theDroneHoldsFireUntilTheConnIsTakenThenTheConnFightsBack() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ShipKey halcyon = ctx.ship(HalcyonHull.SHIP_NAME).key();
        ShipKey drone = ctx.ship(SandboxScenario.DRONE).key();
        rig.harness.runUntil(rig.manager, SoloScenario.DRONE_FIRE_GAP_TICKS * 2, () -> false);
        assertFalse(rig.transcript().contains("the drone opens fire"), "nobody holds her Conn yet");

        CrewSeat conn = ctx.crew().seat("pilot at the Conn", ctx.ship(HalcyonHull.SHIP_NAME), StationRoles.CONN,
                true);
        rig.harness.runUntil(rig.manager, SoloScenario.DRONE_FIRE_GAP_TICKS + 4, () -> false);
        assertTrue(rig.transcript().contains("the drone opens fire"), rig.transcript());
        assertTrue(ctx.crew().history().stream().anyMatch(line -> line.contains("Target Drone gunner pressed Fire")),
                "the drone's gunner presses Fire once the Conn is taken: " + ctx.crew().history());

        // The one seat designates the drone and fires her phasers: WEAPONS through the CONN role.
        Optional<ShipKey> held = Optional.empty();
        for (int press = 0; press < 8 && !held.equals(Optional.of(drone)); press++) {
            CrewAction next = ctx.crew().nextTarget(conn);
            rig.harness.runUntil(rig.manager, 20, () -> false);
            held = ctx.crew().designated(conn);
            rig.run.note("conn " + next.describe());
        }
        assertEquals(Optional.of(drone), held, "the Conn's own array designates the drone: "
                + ctx.crew().history());
        // Her survey array looks forward, so the Conn classifies what she is pointed at and the lock completes:
        // a light search array alone resolves nothing past a bearing and a range band.
        ScenarioReadouts locks = new ScenarioReadouts(ctx.systems());
        rig.harness.runUntil(rig.manager, 600, () -> locks.lock(conn, drone) == LockState.LOCKED);
        assertEquals(LockState.LOCKED, locks.lock(conn, drone), "the Conn locks the drone: "
                + locks.contact(conn, drone).map(c -> c.tier() + " " + c.state()).orElse("no contact"));
        assertTrue(locks.contact(conn, drone).map(c -> c.tier().atLeast(ScanTier.BETTER)).orElse(false),
                "the drone is classified");
        CrewAction fire = ctx.crew().fire(conn);
        rig.harness.runUntil(rig.manager, 4, () -> false);
        assertTrue(fire.refusedLocally().isEmpty(), fire.describe());
        String report = ctx.crew().drainReport(fire);
        assertFalse(report.contains("REFUSED") || report.contains("NOT_AUTHORISED"), report);
        assertTrue(ctx.crew().history().stream().anyMatch(line -> line.contains(halcyon.toString())
                || line.contains("pilot at the Conn")), ctx.crew().history().toString());
        rig.manager.stop();
    }

    @Test
    void everyManeuverFromTheConnKeepsCarryingHerWeight() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ScenarioShip halcyon = ctx.ship(HalcyonHull.SHIP_NAME);
        rig.harness.world.recentreOnBlocks(halcyon.key(), KG_PER_BLOCK);
        rig.harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        rig.harness.runUntil(rig.manager, 3, () -> false);
        CrewSeat conn = ctx.crew().seat("pilot at the Conn", halcyon, StationRoles.CONN, true);
        List<String> failures = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        for (HelmManeuvers.Key key : List.of(HelmManeuvers.ALL_STOP, HelmManeuvers.FORWARD, HelmManeuvers.BACK,
                HelmManeuvers.PORT, HelmManeuvers.STARBOARD, HelmManeuvers.YAW_LEFT, HelmManeuvers.YAW_RIGHT,
                HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN, HelmManeuvers.ROLL_LEFT,
                HelmManeuvers.ROLL_RIGHT)) {
            CrewAction press = ctx.crew().helm(conn, key);
            rig.harness.runUntil(rig.manager, 3, () -> false);
            assertTrue(press.refusedLocally().isEmpty(), press.describe());
            PropulsionSolution s = ctx.systems().propulsion().solutionOf(halcyon.key()).orElseThrow();
            double mass = rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(halcyon.key()))
                    .orElseThrow().mass().massKg();
            double weight = mass * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
            double asked = s.request().supportMetresPerSecondSquared().length() * mass;
            if (asked < 0.99 * weight) {
                failures.add(key.translationKey() + " asked for " + asked / weight + " of her weight");
            }
            double y = s.allocation().achieved().forceNewtons().y();
            log.append(String.format("%-28s outcome=%s achievedY/W=%.3f%n", key.translationKey(),
                    s.allocation().outcome(), y / weight));
            if (y < 0.95 * weight) {
                failures.add(key.translationKey() + " delivered " + y / weight + " of her weight");
            }
        }
        rig.manager.stop();
        assertTrue(failures.isEmpty(), failures + "\n" + log);
    }

    /**
     * The solo smoke's Down beat in {@code voidcraft:space}: Up until she climbs, All Stop, then Down held for the four
     * seconds the smoke holds it, at the engine's three physics steps a tick, weighed and turned by her own blocks.
     * Live, her only downward thrust sat 6 m aft of her centre of mass, so every Down was a pitch couple that only an
     * aft lift engine (pushing up) could cancel: the allocator flipped between pitching her and pushing her up, her
     * bow reversers pushed her astern, and she tipped to 40 degrees still climbing at 7 m/s.
     */
    @Test
    void weightlessDownAfterAClimbSlowsHerLevelAndNeverPushesHerUp() {
        Rig rig = new Rig();
        ScenarioContext ctx = rig.run.context();
        ScenarioShip halcyon = ctx.ship(HalcyonHull.SHIP_NAME);
        var world = rig.harness.world;
        world.moveToDimension(halcyon.key(), DimensionGravity.SPACE, world.frameOf(halcyon.key()).worldAnchor());
        world.recentreOnBlocks(halcyon.key(), ScenarioHarness.ENGINE_MASSES);
        world.setMomentOfInertia(halcyon.key(), inertiaOfBlocks(1_000.0));
        world.integrateRotation(true);
        world.linearDamping(0.0);
        world.gravity(0.0);
        rig.harness.physicsStepsPerTick = 3;
        rig.harness.runUntil(rig.manager, 3, () -> false);
        CrewSeat conn = ctx.crew().seat("pilot at the Conn", halcyon, StationRoles.CONN, true);
        rig.harness.runUntil(rig.manager, 3, () -> false);

        ctx.crew().helm(conn, HelmManeuvers.UP);
        rig.harness.runUntil(rig.manager, 80, () -> false);
        assertTrue(velocity(rig, halcyon).y() > 5.0, "Up climbs her: " + velocity(rig, halcyon));
        ctx.crew().helm(conn, HelmManeuvers.ALL_STOP);
        rig.harness.runUntil(rig.manager, 30, () -> false);

        CrewAction down = ctx.crew().helm(conn, HelmManeuvers.DOWN);
        assertTrue(down.refusedLocally().isEmpty(), down.describe());
        int ticks = 80;
        double tilt = 0.0;
        List<String> upward = new ArrayList<>();
        for (int tick = 0; tick < ticks; tick++) {
            rig.harness.runUntil(rig.manager, 1, () -> false);
            ShipFrame frame = world.frameOf(halcyon.key());
            tilt = Math.max(tilt, tiltDegrees(frame));
            PropulsionSolution s = ctx.systems().propulsion().solutionOf(halcyon.key()).orElseThrow();
            double lift = s.allocation().achieved().forceNewtons().dot(frame.toModel(new WorldVector(0, 1, 0)));
            if (lift > 1.0) {
                upward.add("tick " + tick + ": " + Math.round(lift) + " N up, " + s.allocation().outcome());
            }
        }
        WorldVector after = velocity(rig, halcyon);
        double mass = world.state().kinematicsOf(world.handleOf(halcyon.key())).orElseThrow().mass().massKg();
        rig.manager.stop();

        assertTrue(tilt < 1.0, "she stays level while Down is held: " + tilt + " degrees");
        assertTrue(upward.isEmpty(), "Down never pushes her up: " + upward);
        double downward = HalcyonHull.DOWN_THRUSTERS.size() * ThrusterRatings.maxThrustNewtons(
                ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.STANDARD);
        double reachable = downward / mass * ticks / 20.0;
        // Sideways drift is the allocator's residual while it trims her roll, and grows with the thrust she has: it is
        // bounded against the burn (a tenth of it), not in m/s, so a stronger Down is not read as a sideways shove.
        assertTrue(Math.hypot(after.x(), after.z()) < 0.1 * reachable, String.format(
                "and never sends her sideways or astern: %s against %.3f m/s reachable", after, reachable));
        // The legacy hover preset servos to -10 m/s; a stronger fit reaches its target before the burn ends.
        assertEquals(-10.0, after.y(), 1.0, "Down reaches the hover descent target: " + after);
    }

    /** Real discovered components, mass and inertia, through the production bounded allocator. */
    @Test
    void fighterFitHasUsefulAuthorityInEveryForceAndTorqueDirection() {
        Rig rig = new Rig();
        ScenarioShip ship = prepareWeightless(rig);
        List<String> failures = new ArrayList<>();
        List<ModelVector> axes = List.of(new ModelVector(1, 0, 0), new ModelVector(0, 1, 0),
                new ModelVector(0, 0, 1));
        var kinematics = rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(ship.key()))
                .orElseThrow();
        for (int axis = 0; axis < 3; axis++) {
            for (int sign : List.of(-1, 1)) {
                ModelVector direction = axes.get(axis).scaled(sign);
                PropulsionSolution translation = allocate(rig, ship,
                        new AccelerationRequest(direction.scaled(20), ModelVector.ZERO));
                ModelVector linear = translation.allocation().achieved().forceNewtons()
                        .scaled(1.0 / kinematics.mass().massKg());
                double minimum = axis == 2 && sign > 0 ? 5.0 : 2.0;
                if (linear.dot(direction) < minimum) {
                    failures.add("translation " + direction + " achieved " + linear + ", minimum " + minimum);
                }
                // Assess attitude error against this hull's measured inertia, in the same units as the stick.
                ModelVector parasiticAngular = kinematics.momentOfInertia().inverseTimes(
                        translation.allocation().achieved().torqueNewtonMetres());
                assertTrue(parasiticAngular.length() < 0.03,
                        "translation attitude error stays below 7.5% of full rotation stick: " + parasiticAngular);
                PropulsionSolution rotation = allocate(rig, ship,
                        new AccelerationRequest(ModelVector.ZERO, direction.scaled(0.4)));
                ModelVector angular = kinematics.momentOfInertia().inverseTimes(
                        rotation.allocation().achieved().torqueNewtonMetres());
                if (angular.dot(direction) < 0.3) {
                    failures.add("rotation " + direction + " achieved " + angular + ", minimum 0.3");
                }
                System.out.println("HALCYON FIT axis=" + direction + " linear=" + linear + " angular=" + angular
                        + " translationAngular=" + parasiticAngular);
                assertTrue(rotation.allocation().achieved().forceNewtons().length()
                        / kinematics.mass().massKg() < 0.15,
                        "turning has bounded parasitic translation: " + rotation.allocation());
            }
        }
        rig.manager.stop();
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void fighterFitHasFastTurningAuthorityWithoutAnUncommandedShove() {
        Rig rig = new Rig();
        ScenarioShip ship = prepareWeightless(rig);
        var body = rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(ship.key())).orElseThrow();
        List<ModelVector> axes = List.of(new ModelVector(1, 0, 0), new ModelVector(0, 1, 0),
                new ModelVector(0, 0, 1));
        List<String> failures = new ArrayList<>();
        for (int axis = 0; axis < axes.size(); axis++) {
            for (int sign : List.of(-1, 1)) {
                ModelVector direction = axes.get(axis).scaled(sign);
                var wrench = allocate(rig, ship, new AccelerationRequest(ModelVector.ZERO, direction.scaled(2)))
                        .allocation().achieved();
                ModelVector angular = body.momentOfInertia().inverseTimes(wrench.torqueNewtonMetres());
                double minimum = axis == 1 ? 1.5 : 1.9;
                if (angular.dot(direction) < minimum) {
                    failures.add(direction + " achieved " + angular + "; needs " + minimum + " rad/s²");
                }
                assertTrue(wrench.forceNewtons().length() / body.mass().massKg() < 0.15,
                        "a rapid turn cannot trade away neutral translation: " + wrench);
                System.out.println("HALCYON FAST axis=" + direction + " angular=" + angular);
            }
        }
        rig.manager.stop();
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void fighterFitKeepsForwardAuthorityWhileStrafingAndYawing() {
        Rig rig = new Rig();
        ScenarioShip ship = prepareWeightless(rig);
        PropulsionSolution mixed = allocate(rig, ship, new AccelerationRequest(new ModelVector(20, 0, 20),
                new ModelVector(0, 0.4, 0)));
        var kinematics = rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(ship.key()))
                .orElseThrow();
        ModelVector linear = mixed.allocation().achieved().forceNewtons().scaled(1.0 / kinematics.mass().massKg());
        ModelVector angular = kinematics.momentOfInertia().inverseTimes(
                mixed.allocation().achieved().torqueNewtonMetres());
        rig.manager.stop();
        System.out.println("HALCYON FIT mixed linear=" + linear + " angular=" + angular);
        assertTrue(linear.x() > 1.5 && linear.z() > 1.5,
                "diagonal translation retains forward and side thrust while turning: " + linear);
        assertTrue(angular.y() > 0.25, "yaw retains physical authority in a combined demand: " + angular);
    }

    @Test
    void forwardFlightBrakesThroughTheConnWithinSixSeconds() {
        Rig rig = new Rig();
        ScenarioShip ship = prepareWeightless(rig);
        CrewSeat conn = rig.run.context().crew().seat("braking pilot", ship, StationRoles.CONN, true);
        rig.harness.runUntil(rig.manager, 3, () -> false);
        rig.harness.world.setVelocities(ship.key(), new WorldVector(0, 0, 20), WorldVector.ZERO);
        CrewAction stop = rig.run.context().crew().helm(conn, HelmManeuvers.EMERGENCY_STOP);
        assertTrue(stop.refusedLocally().isEmpty(), stop.describe());
        rig.harness.runUntil(rig.manager, 120, () -> false);
        String report = rig.run.context().crew().drainReport(stop);
        assertFalse(report.contains("REFUSED"), report);
        WorldVector after = velocity(rig, ship);
        System.out.println("HALCYON FIT brake final=" + after + " report=" + report);
        rig.manager.stop();
        assertTrue(after.length() < 5.0, "20 m/s forward physically brakes below 5 m/s in 6 s: " + after);
    }

    @Test
    void damagedReversersLoseAuthorityAndADeadPlantCannotBrake() {
        Rig rig = new Rig();
        ScenarioShip ship = prepareWeightless(rig);
        AccelerationRequest reverse = new AccelerationRequest(new ModelVector(0, 0, -20), ModelVector.ZERO);
        double healthy = -allocate(rig, ship, reverse).allocation().achieved().forceNewtons().z();
        for (ComponentRecord record : rig.harness.registry.recordsOf(ship.key())) {
            if (HalcyonHull.REVERSE_THRUSTERS.stream().map(ship::local).toList()
                    .contains(record.placement().cell())) {
                rig.harness.registry.update(record.key(), ship.key(), record.revision(),
                        record.health().withCurrent(record.health().maximum() / 2),
                        ComponentOperatingState.DEGRADED, record.extension(), ComponentCause.DAMAGE,
                        rig.run.context().now()).orElseThrow();
            }
        }
        PropulsionSolution damaged = allocate(rig, ship, reverse);
        double reduced = -damaged.allocation().achieved().forceNewtons().z();
        assertEquals(0.5, reduced / healthy, 0.02, "half integrity means half reverse thrust");
        assertTrue(damaged.allocation().residual().forceNewtons().length() > 0, "unmet demand stays visible");
        for (ComponentRecord record : rig.harness.registry.recordsOf(ship.key())) {
            if (HalcyonHull.REACTORS.stream().map(ship::local).toList().contains(record.placement().cell())
                    || ship.local(HalcyonHull.BATTERY).equals(record.placement().cell())) {
                rig.harness.registry.update(record.key(), ship.key(), record.revision(),
                        record.health().withCurrent(0), ComponentOperatingState.DESTROYED, record.extension(),
                        ComponentCause.DAMAGE, rig.run.context().now()).orElseThrow();
            }
        }
        rig.harness.runUntil(rig.manager, 40, () -> false);
        PropulsionSolution starved = allocate(rig, ship, reverse);
        rig.manager.stop();
        assertEquals(0.0, starved.allocation().achieved().forceNewtons().length(), 1e-6,
                "no reactors or storage means no physical braking");
        assertTrue(starved.feasibility().feasible().isEmpty(), "unpowered actuators are excluded before solving");
    }

    private static ScenarioShip prepareWeightless(Rig rig) {
        ScenarioShip ship = rig.run.context().ship(HalcyonHull.SHIP_NAME);
        var world = rig.harness.world;
        world.moveToDimension(ship.key(), DimensionGravity.SPACE, world.frameOf(ship.key()).worldAnchor());
        world.recentreOnBlocks(ship.key(), ScenarioHarness.ENGINE_MASSES);
        world.setMomentOfInertia(ship.key(), inertiaOfBlocks(1_000));
        world.integrateRotation(true);
        world.linearDamping(0);
        world.gravity(0);
        rig.harness.physicsStepsPerTick = 3;
        rig.harness.runUntil(rig.manager, 3, () -> false);
        return ship;
    }

    private static PropulsionSolution allocate(Rig rig, ScenarioShip ship, AccelerationRequest request) {
        var world = rig.harness.world;
        var propulsion = rig.harness.propulsion;
        var handle = world.handleOf(ship.key());
        propulsion.bindActiveShips(world.directory(), world.state());
        new PropulsionCommands(propulsion, rig.harness.registry).requestAcceleration(
                PropulsionCommandOrigin.SERVER, handle, request).orElseThrow();
        return propulsion.solveOne(handle, rig.run.context().now()).orElseThrow();
    }

    private static WorldVector velocity(Rig rig, ScenarioShip ship) {
        return rig.harness.world.state().kinematicsOf(rig.harness.world.handleOf(ship.key())).orElseThrow()
                .linearVelocityMetresPerSecond();
    }

    private static double tiltDegrees(ShipFrame frame) {
        ModelVector up = frame.toModel(new WorldVector(0, 1, 0));
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, FlightController.SHIP_UP.dot(up)))));
    }

    /** Her blocks as point masses about their own centroid, as {@code StrakeSystemsIntegrationTest} weighs hers. */
    static InertiaTensor inertiaOfBlocks(double kgPerBlock) {
        var cells = HalcyonHull.blueprint().blocks().keySet();
        double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double cy = cells.stream().mapToDouble(cell -> cell.y() + 0.5).average().orElseThrow();
        double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        double xx = 0;
        double yy = 0;
        double zz = 0;
        double xy = 0;
        double xz = 0;
        double yz = 0;
        for (BlockCell cell : cells) {
            double x = cell.x() + 0.5 - cx;
            double y = cell.y() + 0.5 - cy;
            double z = cell.z() + 0.5 - cz;
            xx += kgPerBlock * (y * y + z * z);
            yy += kgPerBlock * (x * x + z * z);
            zz += kgPerBlock * (x * x + y * y);
            xy -= kgPerBlock * x * y;
            xz -= kgPerBlock * x * z;
            yz -= kgPerBlock * y * z;
        }
        return new InertiaTensor(xx, xy, xz, xy, yy, yz, xz, yz, zz);
    }
}
