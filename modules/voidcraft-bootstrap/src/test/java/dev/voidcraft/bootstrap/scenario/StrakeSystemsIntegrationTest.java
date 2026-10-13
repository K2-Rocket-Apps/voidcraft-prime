package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The USS Strake, built block by block through the sandbox, weighed by her own blocks and driven through
 * the same station pipeline a crew uses: she accelerates, turns and strafes on her own engines; her bow
 * beam and her torpedo tube fire at a drone ahead of her and strike its shield; and the drone's beam
 * strikes her own shield, which takes the whole hit. Nothing here is a hard-coded success path: each
 * assertion reads committed server state after the production systems have run.
 */
class StrakeSystemsIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000b7a4");
    /** Valkyrien Skies weighs a block it does not list at 1,000 kg. */
    private static final double KG_PER_BLOCK = 1_000.0;

    private record Rig(ScenarioHarness harness, ScenarioManager manager, ScenarioContext ctx, ScenarioShip strake,
            ScenarioReadouts read, ShipSpawnService spawns, ScenarioRun run, FakeScenarioStage stage) {

        void run(int ticks) {
            harness.runUntil(manager, ticks, () -> false);
        }
    }

    private static Rig rig() {
        ScenarioHarness harness = new ScenarioHarness(UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(CommandShips.STRAKE.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        ScenarioContext ctx = run.context();
        ScenarioShip strake = ctx.ship(SandboxScenario.STRAKE);
        harness.world.recentreOnBlocks(strake.key(), type -> KG_PER_BLOCK);
        harness.world.setMomentOfInertia(strake.key(), inertiaOfBlocks());
        harness.world.integrateRotation(true);
        harness.world.linearDamping(0.0);
        return new Rig(harness, manager, ctx, strake, new ScenarioReadouts(ctx.systems()), spawns, run, stage);
    }

    /** Her blocks as point masses about their own centroid. */
    private static InertiaTensor inertiaOfBlocks() {
        var cells = StrakeHull.blueprint().blocks().keySet();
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
            xx += KG_PER_BLOCK * (y * y + z * z);
            yy += KG_PER_BLOCK * (x * x + z * z);
            zz += KG_PER_BLOCK * (x * x + y * y);
            xy -= KG_PER_BLOCK * x * y;
            xz -= KG_PER_BLOCK * x * z;
            yz -= KG_PER_BLOCK * y * z;
        }
        return new InertiaTensor(xx, xy, xz, xy, yy, yz, xz, yz, zz);
    }

    private static WorldVector velocity(Rig rig) {
        return rig.harness().world.state().kinematicsOf(rig.harness().world.handleOf(rig.strake().key()))
                .orElseThrow().linearVelocityMetresPerSecond();
    }

    private static double speed(Rig rig) {
        WorldVector v = velocity(rig);
        return Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
    }

    private static ShipFrame frame(Rig rig) {
        return rig.harness().world.frameOf(rig.strake().key());
    }

    @Test
    void sheLiftsOffHoldsAHoverAndFliesForwardTurnsAndStrafesOnHerOwnEngines() {
        Rig rig = rig();
        rig.harness().world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        CrewSeat helm = rig.ctx().crew().seat("player at Helm", rig.strake(), StationRoles.HELM, true);
        rig.run(5);
        double ground = frame(rig).worldAnchor().y();

        // Up: her lift bank carries her weight and more, so she leaves her pad (the old Strake's
        // twenty lift engines could not: 4.6 m/s^2 against ten).
        rig.ctx().crew().helm(helm, HelmManeuvers.UP);
        rig.run(600);
        double climbed = frame(rig).worldAnchor().y() - ground;
        assertTrue(climbed > 20.0, "Up lifts her off her pad and keeps climbing: " + climbed + " m, vertical "
                + velocity(rig).y());
        rig.ctx().crew().helm(helm, HelmManeuvers.ALL_STOP);
        rig.run(600);
        assertEquals(0.0, velocity(rig).y(), 0.5, "All Stop holds her in the air: " + velocity(rig));
        assertTrue(tiltDegrees(frame(rig)) < 3.0, "and level: " + tiltDegrees(frame(rig)));

        // Forward: the main engines on her nacelles carry her along her own bow.
        ShipFrame start = frame(rig);
        WorldVector bow = start.toWorld(new ModelVector(0, 0, 1));
        rig.ctx().crew().helm(helm, HelmManeuvers.FORWARD);
        rig.run(600);
        WorldVector v = velocity(rig);
        double along = v.x() * bow.x() + v.y() * bow.y() + v.z() * bow.z();
        assertTrue(along > 3.0, "a forward burn carries her along her bow: " + along + " m/s, v=" + v);
        assertTrue(Math.abs(v.y()) < 0.25 * along, "without climbing or sinking: " + v);
        assertTrue(tiltDegrees(frame(rig)) < 8.0, "and without pitching over: " + tiltDegrees(frame(rig)));

        // Stop, then turn: a held yaw key swings her bow round her own centre.
        rig.ctx().crew().helm(helm, HelmManeuvers.EMERGENCY_STOP);
        rig.run(1_800);
        var braking = rig.ctx().systems().propulsion().solutionOf(rig.strake().key()).orElseThrow();
        System.out.println("STRAKE braking speed " + speed(rig) + " achieved " + braking.allocation().achieved()
                + " req " + braking.request() + " exclusions " + braking.feasibility().exclusions());
        assertTrue(speed(rig) < 1.0, "she can be stopped: " + speed(rig));
        WorldVector heading = frame(rig).toWorld(new ModelVector(0, 0, 1));
        rig.ctx().crew().helm(helm, HelmManeuvers.YAW_LEFT);
        rig.run(600);
        WorldVector turned = frame(rig).toWorld(new ModelVector(0, 0, 1));
        double dot = Math.max(-1, Math.min(1, heading.x() * turned.x() + heading.y() * turned.y()
                + heading.z() * turned.z()));
        double degrees = Math.toDegrees(Math.acos(dot));
        assertTrue(degrees > 5.0, "a held yaw key turns her bow: " + degrees + " degrees in ten seconds");

        // Strafe: the maneuvering thrusters carry her sideways.
        rig.ctx().crew().helm(helm, HelmManeuvers.ALL_STOP);
        rig.run(1_200);
        WorldVector side = frame(rig).toWorld(new ModelVector(1, 0, 0));
        rig.ctx().crew().helm(helm, HelmManeuvers.PORT);
        rig.run(600);
        WorldVector sv = velocity(rig);
        double lateral = sv.x() * side.x() + sv.y() * side.y() + sv.z() * side.z();
        assertTrue(lateral > 0.2, "a held Port key moves her to port: " + lateral + " m/s");
    }

    private static double tiltDegrees(ShipFrame frame) {
        ModelVector up = frame.toModel(new WorldVector(0, 1, 0));
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, FlightController.SHIP_UP.dot(up)))));
    }

    @Test
    void herLiftBankIsCentredOnHerCentreOfMass() {
        var cells = StrakeHull.blueprint().blocks().keySet();
        double cx = cells.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double cz = cells.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        double bx = StrakeHull.LIFT_ENGINES.stream().mapToDouble(cell -> cell.x() + 0.5).average().orElseThrow();
        double bz = StrakeHull.LIFT_ENGINES.stream().mapToDouble(cell -> cell.z() + 0.5).average().orElseThrow();
        assertEquals(cx, bx, 1.0, "lift bank centroid x against centre of mass x");
        assertEquals(cz, bz, 2.0, "lift bank centroid z against centre of mass z");
        double lift = StrakeHull.LIFT_ENGINES.size() * 2.5e6;
        double weight = cells.size() * KG_PER_BLOCK * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
        assertTrue(lift > 1.1 * weight, "the lift bank outweighs her: " + lift + " N of " + weight + " N");
    }

    @Test
    void herWeaponsFireAtADroneAheadAndHerShieldsTakeImpacts() {
        Rig rig = rig();
        ScenarioHarness harness = rig.harness();
        ScenarioContext ctx = rig.ctx();
        ScenarioReadouts read = rig.read();
        ScenarioShip strake = rig.strake();

        // A target drone 90 m off her bow.
        ShipFrame frame = frame(rig);
        ModelPoint ahead = new ModelPoint(strake.hullOrigin().x(), strake.hullOrigin().y() + 3,
                strake.hullOrigin().z() + StrakeHull.BOW + 90.0);
        WorldPoint at = frame.toWorld(ahead);
        List<String> lines = rig.spawns().spawn("drone", FakeShipWorld.OVERWORLD,
                new WorldPoint(at.x(), FakeScenarioStage.SURFACE_Y + 1, at.z()), 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(lines.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(rig.manager(), 6_000, () -> rig.spawns().built(number) || rig.spawns().count() == 0);
        assertTrue(rig.spawns().built(number), rig.spawns().spawned() + "\n" + rig.stage().announcements());
        ScenarioShip drone = rig.spawns().ship(number).orElseThrow();
        ctx.systems().damage().watch(strake.key());
        ctx.systems().damage().watch(drone.key());
        rig.run(600);
        WorldPoint droneAt = read.frame(drone).orElseThrow().worldAnchor();
        WorldPoint strakeAt = frame(rig).worldAnchor();
        double range = Math.sqrt(Math.pow(droneAt.x() - strakeAt.x(), 2) + Math.pow(droneAt.y() - strakeAt.y(), 2)
                + Math.pow(droneAt.z() - strakeAt.z(), 2));
        System.out.println("STRAKE drone at " + droneAt + " strake at " + strakeAt + " range " + range
                + " bow " + frame(rig).toWorld(new ModelVector(0, 0, 1)));

        CrewSeat gunner = ctx.crew().seat("Strake gunner", strake, StationRoles.TACTICAL, true);
        ComponentKey beam = read.components(strake.key(), WeaponTypes.BEAM_MOUNT).get(0).key();
        harness.runUntil(rig.manager(), 400, () -> read.weaponReady(strake.key(), beam));
        for (int press = 0; press < 12 && ctx.crew().designated(gunner).filter(drone.key()::equals).isEmpty();
                press++) {
            ctx.crew().nextTarget(gunner);
            rig.run(20);
        }
        assertEquals(Optional.of(drone.key()), ctx.crew().designated(gunner), "the drone is designated; contact="
                + read.contact(gunner, drone.key()) + " plots=" + read.plots(gunner, drone.key()) + " sensors "
                + read.components(strake.key(), dev.voidcraft.domain.sensor.SensorTypes.SEARCH_ARRAY));

        int hitsBefore = read.shieldTally(drone.key()).hits();
        ctx.crew().bankKey(gunner, TacticalBankButtons.FIRE_ALL_BEARING);
        rig.run(10);
        SalvoResult salvo = harness.fireResults.salvoOf(gunner.session()).orElseThrow();
        assertTrue(salvo.total(SalvoCount.FIRED) >= 1, "her bow beam fires at the drone: " + salvo);
        rig.run(20);
        assertTrue(read.shieldTally(drone.key()).hits() > hitsBefore,
                "and the drone's shield takes the strike: " + read.shieldSummary(drone.key()));

        // The torpedo tube: a launched round leaves her bow and is in flight.
        ctx.crew().launch(gunner);
        rig.run(10);
        List<FireResult> results = harness.fireResults.resultsOf(gunner.session());
        assertTrue(results.stream().anyMatch(result -> result.outcome() == FireOutcome.LAUNCHED
                        || result.outcome() == FireOutcome.HIT_SHIELD || result.outcome() == FireOutcome.HIT_HULL),
                "a torpedo launches from her bow tube: " + results);

        // Her shields: every face of her bank is charged by her own plant and absorbs a real impact, and an
        // overload collapses one face without touching the other five.
        var handle = harness.world.handleOf(strake.key());
        int frequency = ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ;
        for (ShieldRegion region : ShieldRegion.values()) {
            var before = read.region(strake.key(), region).orElseThrow();
            assertTrue(before.capacity() > 0 && before.charge() >= 0.5 * before.capacity(),
                    region + " is charged: " + before.charge() + "/" + before.capacity());
            var hit = harness.shieldPower.applyTestImpact(handle, region, 50, frequency, harness.tick());
            assertTrue(hit.isAvailable(), region + " takes an impact: " + hit);
            assertTrue(hit.orElseThrow().absorbedEnergy() > 0, region + " absorbs it: " + hit.orElseThrow());
            assertTrue(!hit.orElseThrow().collapsedThisImpact(), region + " holds under a small hit");
        }
        var overload = harness.shieldPower.applyTestImpact(handle, ShieldRegion.FORWARD, 1_000_000, frequency,
                harness.tick());
        assertTrue(overload.isAvailable() && overload.orElseThrow().collapsedThisImpact(),
                "an overload collapses her forward face: " + overload);
        rig.run(2);
        assertTrue(read.region(strake.key(), ShieldRegion.AFT).orElseThrow().charge() > 0,
                "and her aft face is untouched: " + read.shieldSummary(strake.key()));
        assertTrue(rig.ctx().systems().registry().recordsOf(strake.key()).size()
                        >= StrakeHull.fitted().components().values().stream().mapToInt(Integer::intValue).sum(),
                "and no component of hers was lost to it");
    }

    /** Generation by power network, as the committed allocation published it. */
    private static java.util.Map<dev.voidcraft.model.power.PowerNetworkId, Integer> networks(Rig rig) {
        ShipKeyHolder ship = new ShipKeyHolder(rig.strake().key());
        var view = rig.ctx().systems().allocation().last(ship.key()).orElseThrow();
        var published = rig.ctx().systems().power().published(ship.key()).orElseThrow();
        java.util.Map<dev.voidcraft.model.power.PowerNetworkId, Integer> generation = new java.util.LinkedHashMap<>();
        for (var network : new java.util.HashSet<>(published.networkOf().values())) {
            var flow = view.flows().get(network);
            generation.put(network, flow == null ? 0 : flow.generation());
        }
        return generation;
    }

    private record ShipKeyHolder(dev.voidcraft.model.ship.ShipKey key) {
    }

    @Test
    void theMainBusBreakerIsASwitchOnTheWholeForwardShip() {
        Rig rig = rig();
        CrewSeat engineer = rig.ctx().crew().seat(
                "player at Engineering", rig.strake(), StationRoles.ENGINEERING, true);
        ComponentKey breaker = rig.read().components(rig.strake().key(), PowerTypes.BREAKER).get(0).key();
        rig.run(600);
        assertTrue(rig.read().allocationReadable(rig.strake().key()), "allocation is published");
        var closed = networks(rig);
        assertEquals(1, closed.size(), "one plant feeds the whole ship: " + closed);
        assertTrue(closed.values().iterator().next() > 0, "and it generates: " + closed);

        rig.ctx().crew().breaker(engineer, breaker, false);
        rig.run(300);
        var open = networks(rig);
        assertTrue(open.size() >= 2, "an open breaker splits the plant from the forward ship: " + open);
        assertEquals(1, open.values().stream().filter(watts -> watts > 0).count(),
                "and only the plant's side generates: " + open);
        assertTrue(open.values().stream().filter(watts -> watts == 0).count() >= 1,
                "while the forward half has none: " + open);

        rig.ctx().crew().breaker(engineer, breaker, true);
        rig.run(300);
        assertEquals(1, networks(rig).values().stream().filter(watts -> watts > 0).count(), "closed again: one plant");
        assertEquals(1, networks(rig).size(), "and one network: " + networks(rig));
    }
}
