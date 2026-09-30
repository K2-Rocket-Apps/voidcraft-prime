package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario fleet ship cosco 2} in process: the USS Cosco, built as the sandbox builds her, against
 * a corvette dead ahead of her bow and a torpedo boat off her starboard bow. Each is laid on her skin on
 * its own side and level with it, not on the arena floor far below her rim. She stages with the player
 * at her main bridge's Tactical console; on the start the corvettes open fire and her shields take it.
 */
@Tag("capital")
class FleetCoscoIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0f1");

    @Test
    void theCoscoFightsCorvettesLaidOnHerRim() {
        CoscoHull hull = CoscoSandbox.plan().join();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        List<String> started = manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(2), Optional.of(CommandShips.COSCO.id())));
        assertTrue(started.stream().anyMatch(line -> line.startsWith("Your ship: USS Cosco")), started.toString());
        ScenarioRun run = manager.active().orElseThrow();

        harness.runUntil(manager, 24_000,
                () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "USS Cosco built:", "bus A and bus B run apart",
                "Corvette 1 on station dead ahead", "Corvette 2 on station off her starboard bow",
                "2 corvettes stand round the USS Cosco", "you are on her main bridge at her Tactical console");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(CoscoSandbox.COSCO);
        BlockRegion bounds = hull.bounds();
        // Corvette 1 stands ahead of her bow, and level with the rim it is laid on rather than on the
        // arena floor: in her own frame, past her foremost cell and above her keel.
        ScenarioShip ahead = ctx.ship(FleetScenario.name(0));
        WorldPoint aheadAt = read.frame(ahead).orElseThrow().toWorld(ahead.plateCentre().centreInModel());
        ModelPoint inHers = read.frame(cosco).orElseThrow().toModel(aheadAt);
        double forward = inHers.z() - cosco.hullOrigin().z();
        double up = inHers.y() - cosco.hullOrigin().y();
        assertTrue(forward > bounds.max().z(), "corvette 1 is ahead of her bow: " + forward + " vs " + bounds);
        assertTrue(up > bounds.min().y() + 8, "corvette 1 stands up at her rim, not on the floor: " + up);
        // Corvette 2 is off her starboard (-X) bow.
        ScenarioShip bow = ctx.ship(FleetScenario.name(1));
        ModelPoint bowInHers = read.frame(cosco).orElseThrow().toModel(
                read.frame(bow).orElseThrow().toWorld(bow.plateCentre().centreInModel()));
        assertTrue(bowInHers.x() - cosco.hullOrigin().x() < bounds.min().x() + 40,
                "corvette 2 is off her starboard side: " + bowInHers);
        assertTrue(stage.boardedAt(PLAYER).isPresent(), "the player was put aboard her bridge");
        assertEquals(1, read.components(ahead.key(), WeaponTypes.BEAM_MOUNT).size(), "corvette 1's turret");

        // Every corvette is watched too: none of their fire may land on a corvette, its own or another's.
        ctx.systems().damage().watch(ahead.key());
        ctx.systems().damage().watch(bow.key());
        manager.startStaged("fleet");
        harness.runUntil(manager, 40, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        // They fire in turn, and her shields take it.
        harness.runUntil(manager, 1_600, () -> read.shieldTally(cosco.key()).hits() >= 2);
        assertTrue(read.shieldTally(cosco.key()).hits() >= 2, "the corvettes' fire reached her shields: "
                + read.shieldSummary(cosco.key()) + "\n" + String.join("\n", stage.announcements()));
        // ADR-0090: the torpedo boat launches only at her, and nothing the corvettes fire lands on a
        // corvette, its own hull and shields or the other's.
        harness.runUntil(manager, 600, () -> false);
        assertTrue(String.join("\n", ctx.crew().history()).contains("Corvette 2 gunner pressed Launch"),
                "the torpedo boat launched, having designated her: " + ctx.crew().history());
        for (ScenarioShip corvette : List.of(ahead, bow)) {
            assertEquals(0, read.shieldTally(corvette.key()).hits(), corvette + "'s shields were struck");
            assertEquals(0, read.damage(corvette.key()).cellsDamaged(), corvette + "'s hull was struck");
        }

        List<String> stopped = manager.stop();
        assertTrue(stopped.stream().anyMatch(line -> line.startsWith("Cleanup complete")), stopped.toString());
        assertEquals(0, stage.liveShips(), "her, both corvettes and nothing else were deleted");
    }
}
