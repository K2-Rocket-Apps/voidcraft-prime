package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * {@code scenario fleet ship cosco 2} (and {@code ship tempest 2}, Issue #337) in process: the capital hull,
 * built as the sandbox builds her, against
 * a corvette dead ahead of her bow and a torpedo boat off her starboard bow. Each is laid on her skin on
 * its own side and level with it, not on the arena floor far below her rim. She stages with the player
 * at her main bridge's Tactical console; on the start the corvettes open fire. They stand inside her shield
 * bubble, so since ADR-0064 Amendment 3 their fire reaches her hull, not her shields.
 */
@Tag("capital")
class FleetCoscoIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0f1");

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theCapitalHullFightsCorvettesLaidOnHerRim(HullProfile profile) {
        CoscoHull hull = CoscoSandbox.plan(profile).join();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        List<String> started = manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(2), Optional.of(profile.id())));
        assertTrue(started.stream().anyMatch(line -> line.startsWith("Your ship: " + profile.shipKey())),
                started.toString());
        ScenarioRun run = manager.active().orElseThrow();

        harness.runUntil(manager, 24_000,
                () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, profile.shipKey() + " built:", "bus A and bus B run apart",
                "Corvette 1 on station dead ahead", "Corvette 2 on station off her starboard bow",
                "2 corvettes stand round the " + profile.shipKey(),
                "you are on her main bridge at her Tactical console");

        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(profile.shipKey());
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
        // Task #54: held still while she was streamed in, and let go once whole. Issue #340: unless her drydock clamps
        // hold her, which they do for the Tempest, who is held where her build left her until something pushes her.
        assertEquals(profile.clampedOnDrydock() ? Set.of(cosco.key()) : Set.of(), stage.heldStill(),
                "who is held on a drydock");
        assertEquals(1, read.components(ahead.key(), WeaponTypes.BEAM_MOUNT).size(), "corvette 1's turret");

        // Every corvette is watched too: none of their fire may land on a corvette, its own or another's.
        ctx.systems().damage().watch(ahead.key());
        ctx.systems().damage().watch(bow.key());
        ctx.systems().damage().watch(cosco.key());
        manager.startStaged("fleet");
        harness.runUntil(manager, 40, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure());
        // They fire in turn from inside her bubble (ADR-0064 Amendment 3): it reaches her hull, and her shields
        // are never charged with it.
        harness.runUntil(manager, 1_600, () -> read.damage(cosco.key()).cellsDamaged() >= 1);
        assertTrue(read.damage(cosco.key()).cellsDamaged() >= 1, "the corvettes' fire reached her hull: "
                + read.shieldSummary(cosco.key()) + "\n" + String.join("\n", stage.announcements()));
        assertEquals(0, read.shieldTally(cosco.key()).hits(),
                "fire from inside her bubble never touched her shields: " + read.shieldSummary(cosco.key()));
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

    /**
     * Task #54: {@code scenario fleet ship cosco 8} failed at its fourth corvette, whose plate would have
     * stood at y 429 in a world built to 319. A corvette's plate is laid level with the point of hers it is
     * laid on, and her top can stand higher than any plate may. Here the limit is brought down to 200 once
     * she is built, so that her saucer's rim and nacelles stand above it: every corvette must still be laid,
     * each on a point of hers it can be laid level with, and none above the limit. Once all eight stand, the
     * run holds loaded only the ground the ships stand on.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void eightCorvettesAreLaidUnderTheBuildLimit(HullProfile profile) {
        CoscoSandbox.plan(profile).join();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("fleet", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(8), Optional.of(profile.id())));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 24_000, () -> stage.announcements().stream()
                .anyMatch(line -> line.contains(profile.shipKey() + " built:")) || run.lifecycle().ended());
        // Low enough that her saucer's rim and nacelles stand above it: 200 for the Cosco, whose top stands near
        // 250 over the fake stage's surface; half the Tempest's height above the surface for her.
        int top = profile == HullProfile.COSCO ? 200 : FakeScenarioStage.SURFACE_Y + 50;
        stage.buildTop(top);
        harness.runUntil(manager, 24_000,
                () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n" + transcript);
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip cosco = ctx.ship(profile.shipKey());
        BlockRegion bounds = CoscoSandbox.plan(profile).join().bounds();
        double herTop = read.frame(cosco).orElseThrow()
                .toWorld(cosco.local(new BlockCell(0, bounds.max().y(), 0)).centreInModel()).y();
        assertTrue(herTop > top, "her top stands above the lowered limit, so the test means something: " + herTop);
        assertEquals(profile.clampedOnDrydock() ? Set.of(cosco.key()) : Set.of(), stage.heldStill(),
                "she was let go once whole, unless her drydock clamps hold her");
        for (int i = 0; i < 8; i++) {
            ScenarioShip corvette = ctx.ship(FleetScenario.name(i));
            WorldPoint plate = read.frame(corvette).orElseThrow().toWorld(corvette.plateCentre().centreInModel());
            assertTrue(plate.y() < top - FleetScenario.CORVETTE_HEADROOM + 1,
                    FleetScenario.name(i) + "'s plate stands under the limit: " + plate);
        }
        BlockRegion arena = ctx.requireSite().volume();
        int arenaChunks = ((arena.max().x() >> 4) - (arena.min().x() >> 4) + 1)
                * ((arena.max().z() >> 4) - (arena.min().z() >> 4) + 1);
        int held = ctx.arenaChunks().stream().mapToInt(forced -> forced.chunks().size()).sum();
        assertTrue(held > 0 && held < arenaChunks / 2, "the arena was narrowed: " + held + " of " + arenaChunks);
        manager.stop();
        assertEquals(0, stage.liveShips(), "everything was deleted");
        assertEquals(0, stage.forcedChunks(), "and every chunk the run forced was released");
    }
}
