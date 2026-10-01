package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The owner's duel in process: {@code scenario sandbox ship cosco}, an Endeavour spawned off her stern with
 * {@code ship spawn endeavour}, and {@code engage <ship> on all} ordered for both, exactly the commands the
 * live duel harness ({@code verification/duel/}) types. Nothing else steers or fires for either ship.
 */
@Tag("capital")
class CoscoDuelIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000d0e1");
    private static final ActorKey CREW = ActorKeys.fromUuid(PLAYER);

    @Test
    void theEndeavourAndTheCoscoFightItOut() {
        CoscoHull hull = CoscoSandbox.plan().join();
        // The server's own default (ADR-0067 D6): the spawned Endeavour is a ship no claim names, and on a live
        // server any attributed attacker may damage it. The harness's default protects it.
        ScenarioHarness harness = new ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips.OPEN);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new SandboxScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.of(CommandShips.COSCO.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(CoscoSandbox.COSCO);
        BlockRegion bounds = hull.bounds();
        // 160 m off her stern, on the ground, as the live harness puts her.
        ModelPoint astern = new ModelPoint(
                cosco.hullOrigin().x() + (bounds.min().x() + bounds.max().x()) / 2.0,
                cosco.hullOrigin().y() + bounds.min().y(),
                cosco.hullOrigin().z() + bounds.min().z() - 160.0);
        WorldPoint origin = read.frame(cosco).orElseThrow().toWorld(astern);
        List<String> lines = spawns.spawn("endeavour", FakeShipWorld.OVERWORLD,
                new WorldPoint(origin.x(), FakeScenarioStage.SURFACE_Y + 1, origin.z()), 0f, Optional.of(PLAYER));
        int number = Integer.parseInt(lines.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(manager, 6_000, () -> spawns.built(number) || spawns.count() == 0);
        assertTrue(spawns.built(number), spawns.spawned() + "\n" + stage.announcements());
        ScenarioShip endeavour = spawns.ship(number).orElseThrow();
        ctx.systems().damage().watch(cosco.key());
        ctx.systems().damage().watch(endeavour.key());
        // Flown as they really fly: weighed and turned by their own blocks, under gravity, with nothing holding
        // their attitude — the fake world's defaults hold every hull level and weightless.
        weigh(harness, cosco);
        weigh(harness, endeavour);
        harness.world.integrateRotation(true);
        harness.world.gravity(AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED);
        harness.world.linearDamping(0.0);

        assertTrue(harness.engageAll.order(harness.world.handleOf(endeavour.key()), true,
                EngagementRules.WEAPONS_FREE, CREW, harness.tick()));
        assertTrue(harness.engageAll.order(harness.world.handleOf(cosco.key()), true,
                EngagementRules.WEAPONS_FREE, CREW, harness.tick()));

        // Where every shot either ship fires ends, and for the first of each ship's misses, which way it went.
        java.util.Map<String, Integer> ends = new java.util.TreeMap<>();
        java.util.Set<ShipKey> described = new java.util.HashSet<>();
        harness.weapons.addShotObserver(shot -> {
            String who = shot.source().equals(cosco.key()) ? "cosco" : shot.source().equals(endeavour.key())
                    ? "endeavour" : "ship#" + shot.source().value();
            ends.merge(who + " " + shot.end() + shot.struck().map(k -> " ship#" + k.value()).orElse("")
                    + shot.submitted().map(r -> r.isAvailable() ? " submitted" : " refused " + r).orElse(""), 1,
                    Integer::sum);
            if (shot.end() == dev.voidcraft.domain.weapon.WeaponShotObserver.End.MISS && described.add(shot.source())
                    && shot.muzzleWorld().isPresent()) {
                ShipKey other = shot.source().equals(cosco.key()) ? endeavour.key() : cosco.key();
                WorldPoint at = harness.world.frameOf(other).worldAnchor();
                var to = at.minus(shot.muzzleWorld().orElseThrow());
                var axis = shot.axisWorld().orElseThrow();
                double angle = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1,
                        to.dot(axis) / (to.length() * axis.length())))));
                System.out.printf(Locale.ROOT, "DUEL first miss by %s: muzzle %s axis %s; the other ship's anchor"
                                + " %.1f m off, %.1f deg off the axis; reach %d%n", who,
                        shot.muzzleWorld().orElseThrow(), axis, to.length(), angle, shot.maxRangeCells());
            }
        });
        // What the damage pipeline made of each hit on either ship.
        java.util.Map<String, Integer> outcomes = new java.util.TreeMap<>();
        harness.damage.addOutcomeObserver(outcome -> {
            ShipKey struck = outcome.queued().request().ship().ship();
            String on = struck.equals(cosco.key()) ? "on cosco" : struck.equals(endeavour.key()) ? "on endeavour"
                    : "on ship#" + struck.value();
            outcomes.merge(on + " " + (outcome.plan().isPresent() ? "committed" : "refused")
                    + outcome.fault().map(f -> " " + f).orElse("")
                    + (outcome.shield().isPresent() ? " shield" : ""), 1, Integer::sum);
        });
        WorldPoint coscoStart = centre(read, cosco);
        for (int beat = 0; beat < 15; beat++) {
            harness.runUntil(manager, 200, () -> false);
            report(harness, read, beat, cosco, endeavour);
        }
        WorldPoint coscoEnd = centre(read, cosco);
        System.out.println("DUEL cosco moved " + distance(coscoStart, coscoEnd) + " m");
        System.out.println("DUEL shot ends " + ends);
        System.out.println("DUEL damage outcomes " + outcomes);
    }

    private static void report(ScenarioHarness harness, ScenarioReadouts read, int beat, ScenarioShip cosco,
            ScenarioShip endeavour) {
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "DUEL beat %d tick %d%n", beat, harness.tick().tick()));
        for (ScenarioShip ship : List.of(cosco, endeavour)) {
            ShipKey key = ship.key();
            out.append(String.format(Locale.ROOT, "  %s ship#%d at %s speed %.1f m/s; shields %s; hits %d;"
                            + " hull cells damaged %d; blocks %d; its rounds in flight %d%n",
                    ship.name(), key.value(), centre(read, ship), read.speed(ship), read.shieldSummary(key),
                    read.shieldTally(key).hits(), read.damage(key).cellsDamaged(),
                    harness.world.placedBlocks(key).size(), read.rounds(key).size()));
            var autopilot = harness.helm.autopilotOf(key);
            out.append(String.format(Locale.ROOT,
                    "    autopilot %s %s to %s, %.1f m off; throttle %s; frame anchor %s%n",
                    autopilot.mode(), autopilot.status(), autopilot.destination().map(Object::toString).orElse("-"),
                    autopilot.distanceMetres().orElse(-1), harness.helm.throttleOf(key),
                    read.frame(ship).map(f -> f.worldAnchor().toString()).orElse("-")));
            for (String line : harness.engageAll.inspect(key, harness.tick())) {
                out.append("    ").append(line).append('\n');
            }
        }
        // What every seat's presses came to: each mount's outcome, and for a refusal why, how far off its axis
        // the target was and how far away.
        for (var session : harness.stationGateway.sessionsOf(CREW)) {
            harness.fireResults.salvoOf(session).ifPresent(salvo -> out.append("  seat ").append(session.session())
                    .append(" at ").append(harness.stationGateway.stationOfSession(session).map(Object::toString)
                            .orElse("-")).append(" last salvo ").append(salvo).append('\n'));
            var results = harness.fireResults.resultsOf(session);
            if (results.isEmpty()) {
                continue;
            }
            java.util.Map<String, Integer> tally = new java.util.TreeMap<>();
            for (var result : results) {
                String key = result.mount() + " " + result.outcome() + result.refusal().map(r -> "/" + r).orElse("");
                tally.merge(key, 1, Integer::sum);
            }
            var last = results.get(results.size() - 1);
            out.append(String.format(Locale.ROOT, "  seat %s at %s: %d results %s; last %s %s off-axis %d deg, range %d"
                            + " of %d m%n", session.session(), harness.stationGateway.stationOfSession(session)
                            .map(Object::toString).orElse("-"), results.size(), tally, last.mount(), last.outcome(),
                    last.offAxisDegrees(), last.rangeMetres(), last.maxRangeMetres()));
        }
        System.out.print(out);
    }

    /** Her mass, centre of mass and inertia from her own blocks, as Valkyrien Skies weighs her. */
    private static void weigh(ScenarioHarness harness, ScenarioShip ship) {
        ToDoubleFunction<BlockTypeId> kg = type -> CoscoBlocks.of(type) == null ? 1_000.0
                : CoscoBlocks.of(type).massKg();
        harness.world.recentreOnBlocks(ship.key(), kg);
        var mass = harness.world.state().kinematicsOf(harness.world.handleOf(ship.key())).orElseThrow().mass();
        var com = mass.centreOfMassInModel();
        double ixx = 0;
        double iyy = 0;
        double izz = 0;
        for (Map.Entry<BlockCell, BlockTypeId> block : harness.world.placedBlocks(ship.key()).entrySet()) {
            double m = kg.applyAsDouble(block.getValue());
            double dx = block.getKey().x() + 0.5 - com.x();
            double dy = block.getKey().y() + 0.5 - com.y();
            double dz = block.getKey().z() + 0.5 - com.z();
            ixx += m * (dy * dy + dz * dz);
            iyy += m * (dx * dx + dz * dz);
            izz += m * (dx * dx + dy * dy);
        }
        harness.world.setMomentOfInertia(ship.key(), new InertiaTensor(ixx, 0, 0, 0, iyy, 0, 0, 0, izz));
        System.out.printf(Locale.ROOT, "DUEL %s weighs %.4g kg, inertia (%.3g, %.3g, %.3g) kg m^2%n",
                ship.name(), mass.massKg(), ixx, iyy, izz);
    }

    private static WorldPoint centre(ScenarioReadouts read, ScenarioShip ship) {
        return read.frame(ship).orElseThrow().toWorld(ship.plateCentre().centreInModel());
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
