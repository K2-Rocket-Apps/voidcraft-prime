package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * Fault 3 of the 2026-12-28 far-ship gallery: a Tempest spawned 10 km from the only player failed at
 * {@code uss-tempest-assemble} after 600 ticks. The world's save showed why: only the ten chunks under her plate
 * were whole, and the other 218 of her shipyard box sat half generated. Minecraft finishes a chunk forced in the
 * background (reads it, makes it whole) only in the server's spare time between ticks, and a server whose ticks fill
 * their 50 ms has none. A build that waits on such chunks must give the chunk system a bounded share of its own tick,
 * or it waits for ever on a busy server, wherever the player stands.
 */
class BackgroundLoadOnABusyServerTest {

    private static final WorldPoint ASIDE = new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    @Test
    void aChunkLoadFinishesOnAServerWithNoTimeToSpare() {
        FakeScenarioStage stage = new FakeScenarioStage(new ScenarioHarness().world);
        stage.noTimeToSpare(8);
        ScenarioBuild.ChunkLoad load = new ScenarioBuild.ChunkLoad(-28_633_200, 12_289_900, -28_633_000, 12_290_200);
        boolean loaded = false;
        int ticks = 0;
        while (!loaded && ticks < 600) {
            loaded = load.advance(stage, FakeShipWorld.OVERWORLD);
            ticks++;
        }
        assertTrue(loaded, "a box forced in the background never loaded: nothing gave the chunk system time ("
                + load + ")");
        assertTrue(stage.finishCalls() > 0);
        load.release(stage);
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void aStreamedShipFarFromEveryPlayerIsBuiltOnABusyServer() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        stage.noTimeToSpare(8);
        ScenarioRun run = start(harness, stage);
        harness.runUntil(manager, 3_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("wait")).orElse(false));

        assertEquals("", run.failure(), () -> "the build failed: " + run.failure() + "\n" + stage.announcements());
        assertEquals("wait", run.currentStep().orElseThrow().label(), "she was built and fitted");
        assertTrue(stage.finishCalls() > 0, "her arena and shipyard were finished by the build, not by idle time");
        manager.stop();
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void aShipyardThatNeverLoadsIsNamedAsSuch() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        // Her arena, round the player, loads; her shipyard, from x = 4,096 on, is never finished at all.
        stage.noTimeToSpare(0, 4_096 >> 4);
        ScenarioRun run = start(harness, stage);
        harness.runUntil(manager, 1_000, () -> run.lifecycle().ended());

        assertTrue(run.failure().contains("-assemble"), run.failure());
        assertTrue(run.failure().contains("shipyard"), () -> "the timeout names what never loaded: " + run.failure());
        assertFalse(run.failure().contains("has not become an active Voidcraft ship"), run.failure());
        // Her shipyard's 32 chunks straddle the starved column: the 16 below it load, the 16 from it never do.
        assertTrue(run.failure().contains("16 of 32 chunks loaded"),
                () -> "it says how much of the shipyard loaded: " + run.failure());
        manager.stop();
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void aShipyardThatLoadsSlowlyButSteadilyIsBuiltHoweverLongItTakes() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        // A chunk every 50 ticks (16 starved chunks, 800 ticks): her shipyard takes longer than 600 ticks in all,
        // and never 600 without a chunk.
        stage.slowToLoad(50, 4_096 >> 4, Integer.MAX_VALUE);
        ScenarioRun run = start(harness, stage);
        harness.runUntil(manager, 6_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("wait")).orElse(false));

        assertEquals("", run.failure(), () -> "a shipyard still loading was given up on: " + run.failure());
        assertEquals("wait", run.currentStep().orElseThrow().label(), "she was built and fitted");
        assertTrue(stage.finishCalls() > 600, "her shipyard took " + stage.finishCalls() + " calls, more than 600");
        manager.stop();
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void aShipyardThatStopsLoadingFailsSixHundredTicksAfterItsLastChunk() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        stage.slowToLoad(50, 4_096 >> 4, 10);
        ScenarioRun run = start(harness, stage);
        harness.runUntil(manager, 6_000, () -> run.lifecycle().ended());

        assertTrue(run.failure().contains("-assemble"), run.failure());
        assertTrue(run.failure().contains("26 of 32 chunks loaded"), // 16 never starved, then 10 slowly
                () -> "it says how much of the shipyard loaded: " + run.failure());
        int sinceLast = stage.finishCalls() - stage.finishCallAtLastLoad();
        assertTrue(sinceLast >= 595 && sinceLast <= 605,
                "it waited 600 ticks from the last chunk that loaded, not from the step's start: " + sinceLast);
        manager.stop();
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void aFixedArenaFarFromEveryPlayerIsTakenOnABusyServer() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        stage.noTimeToSpare(8);
        BlockCell centre = new BlockCell(40_000, FakeScenarioStage.SURFACE_Y + 1, 40_000);
        ScenarioDefinition definition = new ScenarioDefinition() {
            @Override public String id() { return "busy-fixed-arena"; }
            @Override public String title() { return "Busy fixed arena"; }
            @Override public String summary() { return "A fixed arena taken while the server has no time to spare"; }
            @Override public ArenaPlan arena() { return new ArenaPlan(-60, 60, -60, 60, 64); }
            @Override public boolean guardsArena() { return false; }
            @Override public List<ScenarioStep> script(ScenarioRun run) {
                return List.of(ScenarioBuild.fixedArena(FakeShipWorld.OVERWORLD, centre, arena(),
                                List.of(BlockRegion.between(centre.offset(-20, 0, -40), centre.offset(20, 10, 40)))),
                        ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""));
            }
        };
        manager = new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems, stage);
        harness.step(null);
        manager.start(definition.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.empty(),
                OptionalInt.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 1_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("wait")).orElse(false));

        assertEquals("", run.failure(), () -> "the arena was not taken: " + run.failure());
        assertEquals("wait", run.currentStep().orElseThrow().label(), "its spawns loaded and were judged clear");
        assertTrue(stage.finishCalls() > 0);
        manager.stop();
    }

    private ScenarioManager manager;

    private ScenarioRun start(ScenarioHarness harness, FakeScenarioStage stage) {
        ScenarioDefinition definition = new ScenarioDefinition() {
            @Override public String id() { return "busy-streamed-build"; }
            @Override public String title() { return "Busy streamed build"; }
            @Override public String summary() { return "A streamed hull built while the server has no time to spare"; }
            @Override public ArenaPlan arena() { return new ArenaPlan(-40, 40, -40, 40, 32); }
            @Override public boolean guardsArena() { return false; }
            @Override public List<ScenarioStep> script(ScenarioRun run) {
                List<ScenarioStep> steps = new ArrayList<>();
                steps.add(ScenarioBuild.survey());
                steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, "build-pad", r -> {
                    BlockCell cell = r.context().requireSite().cell(0, 0, 0);
                    return BlockRegion.between(new BlockCell(cell.x() - 4, cell.y(), cell.z() - 4),
                            new BlockCell(cell.x() + 4, cell.y(), cell.z() + 4));
                }));
                steps.addAll(ScenarioBuild.streamedShip(ScenarioLifecycle.SETUP, "Far Hull",
                        r -> r.context().requireSite().cell(0, 1, 0), (r, ship) -> ship.plateCentre(),
                        (r, ship) -> new Blueprint().fill(new BlockCell(-6, 1, -40), new BlockCell(6, 3, 40),
                                FakeScenarioStage.STONE).asSource(),
                        ScenarioBuild.fitted(List.of())));
                steps.add(ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""));
                return steps;
            }
        };
        manager = new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems, stage);
        harness.step(null);
        manager.start(definition.id(), new ScenarioStartRequest(FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.empty(),
                OptionalInt.empty()));
        return manager.active().orElseThrow();
    }
}
