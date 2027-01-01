package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoBlocks;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoSpec;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The USS Cosco generator's output goes through the same pipeline a live server runs: a small Cosco
 * ({@link CoscoSpec#TEST_LENGTH}) is streamed into a ship through {@link ScenarioBuild#streamedShip},
 * discovery authors a door component for every door block she has and a controller for every airlock,
 * the atmosphere mirror classifies her, and her compartment topology settles.
 */
class CoscoBuildScenarioTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c05c");

    private static final String SHIP = "Cosco";

    @Test
    void aSmallCoscoIsStreamedDiscoveredAndHerCompartmentsSettle() {
        CoscoHull hull = new CoscoHull(CoscoSpec.TEST_LENGTH);
        int doors = count(hull, CoscoBlocks.Block.BLAST_DOOR) + count(hull, CoscoBlocks.Block.PRESSURE_DOOR);
        int controllers = count(hull, CoscoBlocks.Block.AIRLOCK_CONTROLLER);
        assertTrue(doors > 100 && controllers >= 6, "she has doors and airlocks to discover: " + doors + ", "
                + controllers);
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        SmallCosco scenario = new SmallCosco(hull, doors, controllers);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(scenario), harness.systems,
                stage);
        harness.step(null);
        manager.start(scenario.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, SHIP + " built:", "COSCO settled");

        ScenarioContext ctx = run.context();
        ShipKey ship = ctx.ship(SHIP).key();
        ShipBuildProgress build = ctx.systems().build();
        assertEquals(0L, build.discoveryPendingCells(ship), "discovery has read every cell she has");
        assertEquals(0L, build.atmospherePendingCells(ship), "the atmosphere mirror has classified her");
        assertEquals(doors, typed(ctx, ship, AtmosphereTypes.DOOR), "a door component for every door block");
        assertEquals(controllers, typed(ctx, ship, AtmosphereTypes.AIRLOCK_CONTROLLER),
                "a controller component for every airlock");
        ShipBuildProgress.Topology compartments = build.compartments(ship);
        assertTrue(compartments.current(), "her compartment topology is published: " + compartments);
        assertTrue(compartments.size() > 0, "and holds her rooms: " + compartments);

        // ADR-0097 D3, for a streamed hull too: once she is built only the chunks her blocks stand in stay forced, not
        // the 16 blocks round her bounds she was streamed into.
        BlockRegion extent = harness.world.blocks().extentOf(harness.world.handleOf(ship)).orElseThrow();
        int x0 = extent.min().x() >> 4;
        int x1 = extent.max().x() >> 4;
        int z0 = extent.min().z() >> 4;
        int z1 = extent.max().z() >> 4;
        int own = 0;
        int round = 0;
        for (int x = x0 - 2; x <= x1 + 2; x++) {
            for (int z = z0 - 2; z <= z1 + 2; z++) {
                if (stage.operatorChunkStillForced(x, z)) {
                    if (x >= x0 && x <= x1 && z >= z0 && z <= z1) {
                        own++;
                    } else {
                        round++;
                    }
                }
            }
        }
        assertEquals((x1 - x0 + 1) * (z1 - z0 + 1), own, "every chunk of her own stays forced");
        assertEquals(0, round, "and none round her");

        manager.stop();
        assertEquals(0, stage.forcedChunks(), "every shipyard and arena chunk was released");
    }

    private static int count(CoscoHull hull, CoscoBlocks.Block block) {
        return hull.blockCounts().getOrDefault(block, 0L).intValue();
    }

    private static int typed(ScenarioContext ctx, ShipKey ship, ComponentTypeId type) {
        return (int) ctx.systems().registry().recordsOf(ship).stream().filter(r -> r.typeId().equals(type)).count();
    }

    /** A test-only scenario: the Cosco generator's hull streamed into a ship and left standing. */
    private static final class SmallCosco implements ScenarioDefinition {

        private final CoscoHull hull;
        private final int doors;
        private final int controllers;

        SmallCosco(CoscoHull hull, int doors, int controllers) {
            this.hull = hull;
            this.doors = doors;
            this.controllers = controllers;
        }

        @Override
        public String id() {
            return "coscotest";
        }

        @Override
        public String title() {
            return "COSCO TEST";
        }

        @Override
        public String summary() {
            return "the USS Cosco generator at test length, streamed into a ship";
        }

        @Override
        public ArenaPlan arena() {
            BlockRegion b = hull.bounds();
            int margin = ScaleProbeScenario.ARENA_MARGIN;
            return new ArenaPlan(Math.min(0, b.min().x() - margin), Math.max(0, b.max().x() + margin),
                    Math.min(0, b.min().z() - margin), Math.max(0, b.max().z() + margin),
                    Math.min(ArenaPlan.MAX_HEIGHT, b.max().y() + 16));
        }

        @Override
        public boolean guardsArena() {
            return false;
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            List<ScenarioStep> steps = new ArrayList<>();
            steps.add(ScenarioBuild.survey());
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "cosco-pad", r -> {
                BlockCell at = r.context().requireSite().cell(0, 1, 0);
                return BlockRegion.between(new BlockCell(at.x() - 6, at.y() - 1, at.z() - 30),
                        new BlockCell(at.x() + 6, at.y() - 1, at.z() + 30));
            }));
            steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, SHIP,
                    r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(), (r, ship) -> hull,
                    ScenarioBuild.fitted(List.of(), AtmosphereTypes.DOOR, doors, AtmosphereTypes.AIRLOCK_CONTROLLER,
                            controllers)));
            String[] last = new String[1];
            steps.add(new ScenarioStep("cosco-settle", "the atmosphere mirror and compartment topology to settle",
                    ScenarioLifecycle.SETUP, 2_400, r -> { },
                    r -> {
                        ScenarioContext ctx = r.context();
                        ShipKey ship = ctx.ship(SHIP).key();
                        ShipBuildProgress build = ctx.systems().build();
                        ShipBuildProgress.Topology compartments = build.compartments(ship);
                        String snapshot = build.discoveryPendingCells(ship) + "/" + build.atmospherePendingCells(ship)
                                + "/" + build.atmosphereWholeShipPending(ship) + "/" + compartments;
                        if (build.discoveryPendingCells(ship) == 0 && build.atmospherePendingCells(ship) == 0
                                && !build.atmosphereWholeShipPending(ship)
                                && (compartments.current() || compartments.refusedForSize())) {
                            r.beat("COSCO settled: compartments " + compartments);
                            return StepOutcome.DONE;
                        }
                        boolean moved = !snapshot.equals(last[0]);
                        last[0] = snapshot;
                        return moved ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
                    },
                    r -> "last readings " + last[0], true));
            steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "cosco-stands", "stand until stopped",
                    SandboxScenario.HOLD_TICKS + 1, held -> { },
                    held -> held.stepElapsedTicks() >= SandboxScenario.HOLD_TICKS ? StepOutcome.goTo("cosco-stands")
                            : StepOutcome.CONTINUE,
                    held -> "the Cosco stands until stopped"));
            return steps;
        }
    }
}
