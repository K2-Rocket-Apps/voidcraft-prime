package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The two things a player first does with the Endeavour — walk aboard through her airlock, and
 * lift her off her pad — each checked against her own blueprint and then against the production
 * systems that fly her.
 *
 * <p>Both were broken live. Her doors are two blocks tall, but only the lower leaf of each touched
 * a conduit, and a pressure door is powered only by a conduit it touches: the upper leaves never
 * opened and the gap they left was one block high. And nothing on her pushed up: Helm's UP asked
 * the allocator for a force no actuator could give, so she lifted off only by first flying forward
 * into something.
 */
class EndeavourAirlockAndLiftTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a1f7");

    /**
     * What Valkyrien Skies weighs her blocks at, in kilograms a block: a dedicated server's
     * {@code inspect flight} reported the built Endeavour at 2,499,300 kg for her 2,368 blocks. The
     * fake engine weighs a block at 500 kg about a plate's centre, so the lift budget, and the mass
     * and centre the allocator solves about, are set to the real figure here, not the fake's.
     */
    private static final double MEASURED_KG_PER_BLOCK = 2_499_300.0 / 2_368;

    // ------------------------------------------------------------------ the blueprint

    @Test
    void aPlayerCanWalkFromThePadThroughBothDoorsToTheBridgeAndNotOtherwise() {
        Blueprint hull = EndeavourHull.blueprint();
        Set<BlockCell> doors = new HashSet<>(EndeavourHull.OUTER_DOOR);
        doors.addAll(EndeavourHull.INNER_DOOR);
        BlockCell outside = new BlockCell(-12, 0, 4);
        BlockCell bridge = EndeavourHull.BRIDGE_STANDING;

        assertTrue(walkable(hull, doors, outside, bridge),
                "with both doors open a two-block-tall player walks from the pad to the bridge");
        assertTrue(walkable(hull, doors, bridge, outside), "and back out again");
        assertFalse(walkable(hull, Set.of(), outside, bridge),
                "with the doors shut there is no other way in: the hull is closed");
        Set<BlockCell> lowerLeavesOnly = new HashSet<>();
        lowerLeavesOnly.add(EndeavourHull.OUTER_DOOR.get(0));
        lowerLeavesOnly.add(EndeavourHull.INNER_DOOR.get(0));
        assertFalse(walkable(hull, lowerLeavesOnly, outside, bridge),
                "one open leaf per door is a crawlway, which is exactly the bug");
    }

    @Test
    void everyDoorLeafTouchesAConduitSoEveryLeafIsPowered() {
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();
        for (BlockCell door : concat(EndeavourHull.OUTER_DOOR, EndeavourHull.INNER_DOOR)) {
            assertEquals(AtmosphereTypes.PRESSURE_DOOR, blocks.get(door).type(), door + " is a pressure door");
            assertTrue(neighbours(door).stream().anyMatch(cell -> isConduit(blocks, cell)),
                    door + " touches no conduit, so it would never be served its motor power");
        }
    }

    @Test
    void theLiftEnginesAreBalancedFedAndOutpushHerWeight() {
        Blueprint hull = EndeavourHull.blueprint();
        Map<BlockCell, Blueprint.Placement> blocks = hull.blocks();
        assertEquals(24, EndeavourHull.LIFT_ENGINES.size());
        double sumX = 0;
        double sumZ = 0;
        for (BlockCell engine : EndeavourHull.LIFT_ENGINES) {
            Blueprint.Placement placement = blocks.get(engine);
            assertEquals(ThrusterTypes.LIFT_ENGINE_BLOCK, placement.type(), engine.toString());
            assertEquals(Optional.of(dev.voidcraft.model.space.BlockFacing.DOWN), placement.facing(),
                    engine + " exhausts down");
            assertTrue(neighbours(engine).stream().anyMatch(cell -> isConduit(blocks, cell)),
                    engine + " touches no conduit");
            assertFalse(blocks.containsKey(new BlockCell(engine.x(), engine.y() - 1, engine.z())),
                    engine + "'s exhaust is not blocked");
            sumX += engine.x();
            sumZ += engine.z();
        }
        assertEquals(0.0, sumX, 1e-9, "balanced port and starboard");
        // Centred on her centre of mass as Valkyrien Skies weighs her: every block about the same
        // mass (2,499,300 kg over 2,368 blocks, measured live), so the mass centre is the blocks'
        // centroid. The first bank sat 1.4 m forward of it; flat out, that was 86 MN m of pitch and
        // she went over on her back.
        double centroidZ = blocks.keySet().stream().mapToDouble(BlockCell::z).average().orElseThrow();
        double meanZ = sumZ / EndeavourHull.LIFT_ENGINES.size();
        assertEquals(centroidZ, meanZ, 0.25, "centred fore and aft on her centre of mass");
        double weight = hull.size() * MEASURED_KG_PER_BLOCK * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
        double lift = EndeavourHull.LIFT_ENGINES.size() * ThrusterDiscoveryRules.LIFT_ENGINE_MAX_THRUST_NEWTONS;
        assertTrue(lift >= 1.4 * weight, String.format("lift %.1f MN against a weight of %.1f MN", lift / 1e6,
                weight / 1e6));
    }

    @Test
    void theDorsalEnginesPushHerDownWithoutPitchingHer() {
        // In voidcraft:space nothing else stops a climb: before these she had nothing that pushed down.
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();
        assertEquals(4, EndeavourHull.DORSAL_ENGINES.size());
        double sumX = 0;
        double sumZ = 0;
        for (BlockCell engine : EndeavourHull.DORSAL_ENGINES) {
            Blueprint.Placement placement = blocks.get(engine);
            assertEquals(ThrusterTypes.MAIN_ENGINE_BLOCK, placement.type(), engine.toString());
            assertEquals(Optional.of(dev.voidcraft.model.space.BlockFacing.UP), placement.facing(),
                    engine + " exhausts up, so it pushes down");
            assertTrue(neighbours(engine).stream().anyMatch(cell -> isConduit(blocks, cell)),
                    engine + " touches no conduit");
            assertFalse(blocks.containsKey(new BlockCell(engine.x(), engine.y() + 1, engine.z())),
                    engine + "'s exhaust is not blocked");
            sumX += engine.x();
            sumZ += engine.z();
        }
        assertEquals(0.0, sumX, 1e-9, "balanced port and starboard");
        double centroidZ = blocks.keySet().stream().mapToDouble(BlockCell::z).average().orElseThrow();
        assertEquals(centroidZ, sumZ / EndeavourHull.DORSAL_ENGINES.size(), 0.25,
                "centred fore and aft on her centre of mass");
    }

    // ------------------------------------------------------------------ the production systems

    @Test
    void theLockOpensBothLeavesOfOneDoorAtATimeAndUpLiftsHerFromRest() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER))
                .withShip(CommandShips.ENDEAVOUR.id()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip endeavour = ctx.ship(SandboxScenario.ENDEAVOUR);

        // Outside: the lock cycles out, and BOTH leaves of the outer door open while both inner
        // leaves stay shut — the pressure interlock never opens the two boundaries together.
        stage.walk(PLAYER, world(read, endeavour, new ModelPoint(-9.5, 1.0, 4.5)));
        harness.runUntil(manager, 1_200, () -> allOpen(ctx, endeavour, EndeavourHull.OUTER_DOOR));
        assertTrue(allOpen(ctx, endeavour, EndeavourHull.OUTER_DOOR), "both outer leaves open: "
                + doors(ctx, endeavour));
        assertTrue(allShut(ctx, endeavour, EndeavourHull.INNER_DOOR), "the inner door is shut meanwhile: "
                + doors(ctx, endeavour));
        // In the lock: it cycles through, and the two doors swap.
        stage.walk(PLAYER, world(read, endeavour, new ModelPoint(-5.5, 2.0, 4.5)));
        boolean[] everBoth = {false};
        harness.runUntil(manager, 1_600, () -> {
            everBoth[0] |= anyOpen(ctx, endeavour, EndeavourHull.OUTER_DOOR)
                    && anyOpen(ctx, endeavour, EndeavourHull.INNER_DOOR);
            return allOpen(ctx, endeavour, EndeavourHull.INNER_DOOR);
        });
        assertTrue(allOpen(ctx, endeavour, EndeavourHull.INNER_DOOR), "both inner leaves open: "
                + doors(ctx, endeavour));
        assertTrue(allShut(ctx, endeavour, EndeavourHull.OUTER_DOOR), "the outer door shut first");
        assertFalse(everBoth[0], "no tick had a leaf of each door open at once");
        // The cycle sees the door open once topology has mirrored the leaves it commanded.
        harness.runUntil(manager, 100, () -> ctx.systems().airlocks().last(endeavour.key())
                .flatMap(view -> view.airlocks().stream().findFirst())
                .map(status -> status.phase() == AirlockPhase.UNLOCKED).orElse(false));
        var cycle = ctx.systems().airlocks().last(endeavour.key())
                .flatMap(view -> view.airlocks().stream().findFirst()).orElseThrow();
        assertEquals(AirlockSide.INTERIOR, cycle.target());
        assertTrue(cycle.phase() == AirlockPhase.UNLOCKED || cycle.phase() == AirlockPhase.RESEALING,
                cycle.toString());

        // Every lift engine is fed from the trunk.
        Map<ComponentKey, ActuatorExclusionReason> excluded = excluded(ctx, endeavour);
        List<ComponentRecord> lifters = read.components(endeavour.key(), ThrusterTypes.LIFT_ENGINE);
        assertEquals(EndeavourHull.LIFT_ENGINES.size(), lifters.size(), "every lift engine was discovered");
        CrewSeat helm = ctx.crew().seat("player at Helm", endeavour, StationRoles.HELM, true);
        // ADR-0064 D9 and D10 are FINE HOVER's law since Amendment 1; the Endeavours fit out FULL.
        assertTrue(ctx.crew().vertical(helm, dev.voidcraft.model.helm.HoverVertical.FINE).accepted());
        // Weigh her as the engine does: her own blocks' mass about their own centre. The plate's
        // centre and 500 kg a block let a lift bank 1.4 m off her real centre pass here and put her
        // on her back on a live server.
        harness.world.recentreOnBlocks(endeavour.key(), MEASURED_KG_PER_BLOCK);
        // Under gravity, as Valkyrien Skies flies her: support and hover's climb term are then what
        // actually holds her, not a drift the fake engine would otherwise leave her rising on.
        harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        harness.runUntil(manager, 3, () -> false);

        // UP from rest: straight up, at full lift, with no torque she did not ask for.
        ctx.crew().helm(helm, HelmManeuvers.UP);
        harness.runUntil(manager, 3, () -> false);
        PropulsionSolution up = solution(ctx, endeavour);
        for (ComponentRecord lifter : lifters) {
            assertFalse(excluded(ctx, endeavour).containsKey(lifter.key()), lifter.key() + " "
                    + excluded(ctx, endeavour).get(lifter.key()));
        }
        double totalLift = lifters.size() * ThrusterDiscoveryRules.LIFT_ENGINE_MAX_THRUST_NEWTONS;
        // Up from rest asks her weight plus the climb rate's acceleration, all of it carried as support
        // and none of it as a maneuver (ADR-0064 D9, D10).
        double g = AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
        double climbFromRest =
                AssistGains.STANDARD.dampingLinearPerSecond() * FlightController.HOVER_CLIMB_METRES_PER_SECOND;
        assertEquals(0.0, up.request().linearMetresPerSecondSquared().y(), 1e-9,
                "UP is not a maneuver: " + up.request());
        assertTrue(up.request().supportMetresPerSecondSquared().y() > g + 0.5 * climbFromRest
                && up.request().supportMetresPerSecondSquared().y() <= 1.05 * (g + climbFromRest),
                "UP from rest: " + up.request());
        double mass = up.demand().forceNewtons().y() / up.request().supportMetresPerSecondSquared().y();
        double achievedUp = up.allocation().achieved().forceNewtons().y();
        assertTrue(achievedUp >= Math.min(up.demand().forceNewtons().y(), totalLift) * 0.98,
                "UP from rest achieved " + achievedUp + " N of " + up.demand().forceNewtons().y() + ": " + up);
        assertTrue(achievedUp > mass * AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED * 1.2,
                "and that out-pushes her weight");
        assertTrue(Math.abs(up.allocation().achieved().forceNewtons().x()) < 0.02 * achievedUp
                && Math.abs(up.allocation().achieved().forceNewtons().z()) < 0.02 * achievedUp,
                "straight up: " + up.allocation().achieved());
        double torque = up.allocation().achieved().torqueNewtonMetres().length();
        assertTrue(torque < 0.02 * achievedUp * 10, "without pitching or rolling her: " + torque + " N m");

        // Centred stick after a second of climbing: she is still rising, so hover carries a little less
        // than her weight until the climb is damped out (the altitude hold).
        harness.runUntil(manager, 60, () -> false);
        ctx.crew().helm(helm, HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 3, () -> false);
        PropulsionSolution hold = solution(ctx, endeavour);
        double carried = hold.request().supportMetresPerSecondSquared().y();
        assertTrue(carried < g && carried > 0.0, "hover carries her, easing off to stop the climb: " + hold.request());
        assertEquals(0.0, hold.request().linearMetresPerSecondSquared().y(), 1e-9, "and none of it is a maneuver");
        assertEquals(hold.demand().forceNewtons().y(), hold.allocation().achieved().forceNewtons().y(),
                0.02 * hold.demand().forceNewtons().y(), "and the allocator delivers it");

        // Forward with weight support still uses her main engines: support is not a maneuver.
        ctx.crew().helm(helm, HelmManeuvers.FORWARD);
        harness.runUntil(manager, 3, () -> false);
        PropulsionSolution forward = solution(ctx, endeavour);
        // Her four aft mains burn; her four dorsal mains (nozzles up, for space) sit outside their cones.
        int burning = 0;
        int outsideTheirCones = 0;
        for (ComponentRecord main : read.components(endeavour.key(), ThrusterTypes.MAIN_ENGINE)) {
            ActuatorExclusionReason reason = forward.feasibility().exclusions().get(main.key());
            if (reason == null) {
                burning++;
            } else {
                assertEquals(ActuatorExclusionReason.ALIGNMENT_EXCLUDED, reason, main.key().toString());
                outsideTheirCones++;
            }
        }
        assertEquals(EndeavourHull.MAIN_ENGINES.size(), burning, "every aft main engine burns on Forward");
        assertEquals(EndeavourHull.DORSAL_ENGINES.size(), outsideTheirCones, "and no dorsal one does");
        assertTrue(forward.allocation().achieved().forceNewtons().z() > 0, forward.toString());
        assertTrue(forward.request().supportMetresPerSecondSquared().y() > 0.5 * g,
                "still hovering, the tail of the climb easing her lift: " + forward.request());
        assertEquals(0.0, forward.request().linearMetresPerSecondSquared().y(), 1e-9,
                "and the Forward maneuver stays on her bow (ADR-0064 D10)");
        assertTrue(forward.allocation().achieved().forceNewtons().y() >= 0.98 * forward.demand().forceNewtons().y(),
                "and her vertical demand is met while she burns forward: " + forward.allocation());

        // Yaw, pitch and roll each turn her the way their keys say (ADR-0062's handedness).
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.YAW_LEFT, 1, +1);
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.YAW_RIGHT, 1, -1);
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.PITCH_UP, 0, -1);
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.PITCH_DOWN, 0, +1);
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.ROLL_LEFT, 2, -1);
        assertTorque(ctx, harness, manager, helm, endeavour, HelmManeuvers.ROLL_RIGHT, 2, +1);

        // DOWN from a hover: the lift eases to start a ten metre a second sink, and does not let go
        // (live, letting go dropped her at 50 m/s).
        harness.world.setVelocities(endeavour.key(), WorldVector.ZERO, WorldVector.ZERO);
        ctx.crew().helm(helm, HelmManeuvers.DOWN);
        harness.runUntil(manager, 3, () -> false);
        double downShare = solution(ctx, endeavour).allocation().achieved().forceNewtons().y() / (mass * g);
        assertTrue(downShare > 0.05 && downShare < 0.5, "DOWN eases her lift: " + downShare + " of her weight");

        // A pilot who walks away from her in the air leaves her holding station, not falling.
        ctx.crew().helm(helm, HelmManeuvers.ALL_STOP);
        harness.runUntil(manager, 3, () -> false);
        ctx.crew().release(helm, ctx.now());
        harness.runUntil(manager, 3, () -> false);
        PropulsionSolution abandoned = solution(ctx, endeavour);
        assertEquals(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED,
                abandoned.request().supportMetresPerSecondSquared().y(), 1e-9,
                "an abandoned helm keeps carrying her weight: " + abandoned.request());
        assertEquals(abandoned.demand().forceNewtons().y(), abandoned.allocation().achieved().forceNewtons().y(),
                0.02 * mass * 10, "and damps whatever she was still doing: " + abandoned.request());
        assertTrue(excluded.isEmpty() || excluded.values().stream().noneMatch(
                reason -> reason == ActuatorExclusionReason.POWER_STARVED), "nothing on her is starved: " + excluded);
        manager.stop();
    }

    // ------------------------------------------------------------------ helpers

    private static void assertTorque(ScenarioContext ctx, ScenarioHarness harness, ScenarioManager manager,
            CrewSeat helm, ScenarioShip ship, HelmManeuvers.Key key, int axis, int sign) {
        ctx.crew().helm(helm, key);
        harness.runUntil(manager, 3, () -> false);
        var torque = solution(ctx, ship).allocation().achieved().torqueNewtonMetres();
        double[] components = {torque.x(), torque.y(), torque.z()};
        double others = 0;
        for (int i = 0; i < 3; i++) {
            others = i == axis ? others : Math.max(others, Math.abs(components[i]));
        }
        assertTrue(components[axis] * sign > 1.0e3 && components[axis] * sign >= 2 * others,
                key.translationKey() + " gave torque " + torque);
    }

    private static PropulsionSolution solution(ScenarioContext ctx, ScenarioShip ship) {
        return ctx.systems().propulsion().solutionOf(ship.key()).orElseThrow();
    }

    private static Map<ComponentKey, ActuatorExclusionReason> excluded(ScenarioContext ctx, ScenarioShip ship) {
        return solution(ctx, ship).feasibility().exclusions();
    }

    private static Optional<Boolean> open(ScenarioContext ctx, ScenarioShip ship, BlockCell blueprint) {
        BlockCell cell = ship.local(blueprint);
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        for (ComponentRecord record : read.components(ship.key(), AtmosphereTypes.DOOR)) {
            if (record.placement().cell().equals(cell)) {
                return record.extension().filter(DoorExtension.class::isInstance)
                        .map(extension -> ((DoorExtension) extension).open());
            }
        }
        return Optional.empty();
    }

    private static boolean allOpen(ScenarioContext ctx, ScenarioShip ship, List<BlockCell> door) {
        return door.stream().allMatch(cell -> open(ctx, ship, cell).orElse(false));
    }

    private static boolean anyOpen(ScenarioContext ctx, ScenarioShip ship, List<BlockCell> door) {
        return door.stream().anyMatch(cell -> open(ctx, ship, cell).orElse(false));
    }

    private static boolean allShut(ScenarioContext ctx, ScenarioShip ship, List<BlockCell> door) {
        return door.stream().noneMatch(cell -> open(ctx, ship, cell).orElse(false));
    }

    private static String doors(ScenarioContext ctx, ScenarioShip ship) {
        return "outer " + EndeavourHull.OUTER_DOOR.stream().map(cell -> open(ctx, ship, cell)).toList()
                + ", inner " + EndeavourHull.INNER_DOOR.stream().map(cell -> open(ctx, ship, cell)).toList();
    }

    private static WorldPoint world(ScenarioReadouts read, ScenarioShip ship, ModelPoint blueprint) {
        return read.frame(ship).orElseThrow().toWorld(new ModelPoint(ship.hullOrigin().x() + blueprint.x(),
                ship.hullOrigin().y() + blueprint.y(), ship.hullOrigin().z() + blueprint.z()));
    }

    private static boolean isConduit(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        Blueprint.Placement placement = blocks.get(cell);
        return placement != null && placement.type().equals(EndeavourHull.CONDUIT);
    }

    private static List<BlockCell> neighbours(BlockCell cell) {
        return List.of(new BlockCell(cell.x() + 1, cell.y(), cell.z()), new BlockCell(cell.x() - 1, cell.y(), cell.z()),
                new BlockCell(cell.x(), cell.y() + 1, cell.z()), new BlockCell(cell.x(), cell.y() - 1, cell.z()),
                new BlockCell(cell.x(), cell.y(), cell.z() + 1), new BlockCell(cell.x(), cell.y(), cell.z() - 1));
    }

    private static List<BlockCell> concat(List<BlockCell> a, List<BlockCell> b) {
        List<BlockCell> all = new java.util.ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    /**
     * Whether a Minecraft player — two blocks tall, stepping up at most one block a move with the
     * headroom a jump needs, never through a solid block — can walk from one standing cell to
     * another on the blueprint, standing on the pad ({@code y = -1}, solid everywhere) outside her.
     * Open doors are the only blocks the player may pass through.
     */
    private static boolean walkable(Blueprint hull, Set<BlockCell> openDoors, BlockCell from, BlockCell to) {
        Map<BlockCell, Blueprint.Placement> blocks = hull.blocks();
        ArrayDeque<BlockCell> frontier = new ArrayDeque<>();
        Set<BlockCell> seen = new HashSet<>();
        frontier.add(from);
        seen.add(from);
        while (!frontier.isEmpty()) {
            BlockCell at = frontier.poll();
            if (at.equals(to)) {
                return true;
            }
            for (int[] step : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int dy = 1; dy >= -3; dy--) {
                    BlockCell next = new BlockCell(at.x() + step[0], at.y() + dy, at.z() + step[1]);
                    if (Math.abs(next.x()) > 16 || next.z() < -26 || next.z() > 30 || next.y() < 0 || next.y() > 10) {
                        continue;
                    }
                    if (!stands(blocks, openDoors, next)) {
                        continue;
                    }
                    // Stepping up needs the headroom of a jump over where the player stands now;
                    // stepping down needs the cells it drops through clear.
                    if (dy == 1 && solid(blocks, openDoors, new BlockCell(at.x(), at.y() + 2, at.z()))) {
                        continue;
                    }
                    boolean clear = true;
                    for (int y = next.y() + 2; y <= at.y() + 1 && dy < 0; y++) {
                        clear &= !solid(blocks, openDoors, new BlockCell(next.x(), y, next.z()));
                    }
                    if (clear && seen.add(next)) {
                        frontier.add(next);
                    }
                    break;
                }
            }
        }
        return false;
    }

    private static boolean stands(
            Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> openDoors, BlockCell feet) {
        return !solid(blocks, openDoors, feet)
                && !solid(blocks, openDoors, new BlockCell(feet.x(), feet.y() + 1, feet.z()))
                && solid(blocks, openDoors, new BlockCell(feet.x(), feet.y() - 1, feet.z()));
    }

    private static boolean solid(Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> openDoors, BlockCell cell) {
        if (cell.y() < 0) {
            return true;
        }
        Blueprint.Placement placement = blocks.get(cell);
        if (placement == null || openDoors.contains(cell)) {
            return false;
        }
        BlockTypeId type = placement.type();
        return !type.equals(new BlockTypeId("minecraft", "air"));
    }
}
