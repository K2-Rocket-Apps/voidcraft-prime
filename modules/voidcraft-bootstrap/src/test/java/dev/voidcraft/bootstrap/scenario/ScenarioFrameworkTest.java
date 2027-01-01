package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * ADR-0058's framework on its own: lifecycle, watchdogs, jumps, the per-tick transition bound,
 * refusals, and what a stop gives back. The scripts here do nothing to the world; the scenarios'
 * own integration tests fight real engagements.
 */
class ScenarioFrameworkTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000058");

    private ScenarioHarness harness;
    private FakeScenarioStage stage;

    @BeforeEach
    void setUp() {
        harness = new ScenarioHarness();
        stage = new FakeScenarioStage(harness.world);
    }

    @Test
    void aRunPassesThroughSetupReadyRunningAndCompletesWithItsOutcome() {
        List<ScenarioLifecycle> seen = new ArrayList<>();
        ScenarioManager manager = manager(script("simple", run -> List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "build", "build", r -> seen.add(r.lifecycle())),
                ScenarioStep.act(ScenarioLifecycle.RUNNING, "fight", "fight", r -> seen.add(r.lifecycle())),
                ScenarioStep.act(ScenarioLifecycle.RUNNING, "end", "end", r -> r.outcome("the raider is dark")))));

        List<String> lines = manager.start("simple", request());
        ScenarioRun run = manager.active().orElseThrow();
        assertEquals("Starting scenario: SIMPLE", lines.get(0));
        assertEquals(ScenarioLifecycle.SETUP, run.lifecycle());

        harness.step(manager);
        assertEquals(ScenarioLifecycle.READY, run.lifecycle(), "setup done, nothing pressed yet");
        harness.step(manager);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle());
        assertEquals(List.of(ScenarioLifecycle.SETUP, ScenarioLifecycle.RUNNING), seen);
        assertEquals("the raider is dark", run.outcome());
        assertTrue(stage.announcements().contains("[SIMPLE] Crews at stations. Phase: RUNNING"));
        assertTrue(stage.announcements().contains("[SIMPLE] COMPLETED: the raider is dark"));
    }

    @Test
    void aStepWaitingPastItsWatchdogFailsTheRunWithItsOwnDiagnosis() {
        ScenarioManager manager = manager(script("stuck", run -> List.of(
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "lock", "a lock on the raider", 5,
                        r -> false, r -> "the array was served 0 W"))));
        manager.start("stuck", request());
        ScenarioRun run = manager.active().orElseThrow();

        harness.runUntil(manager, 20, () -> !run.lifecycle().advancing());

        assertEquals("step lock: timed out after 5 ticks waiting for a lock on the raider; the array was served 0 W",
                run.failure());
        assertTrue(stage.announcements().contains("[STUCK] FAILED at " + run.failure()));
        // Nothing was built, so the failed run gave its slot back at once.
        assertEquals(ScenarioLifecycle.CLEANED, run.lifecycle());
        assertTrue(manager.active().isEmpty());
        assertTrue(stage.announcements().stream().anyMatch(line -> line.contains("Nothing was left standing")));
    }

    @Test
    void aFailedRunThatBuiltAShipKeepsItsBattlefieldUntilStopped() {
        ScenarioManager manager = manager(script("kept", run -> List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "build", "build", r -> r.context().addShip(
                        new ScenarioShip("Hull", new dev.voidcraft.model.ship.ShipKey(9_999L),
                                new dev.voidcraft.model.space.BlockCell(0, 0, 0)))),
                ScenarioStep.of(ScenarioLifecycle.RUNNING, "s", "s", 10, r -> { },
                        r -> StepOutcome.fail("the raider escaped"), r -> ""))));
        manager.start("kept", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 5, () -> !run.lifecycle().advancing());
        assertEquals(ScenarioLifecycle.FAILED, run.lifecycle());
        assertTrue(manager.active().isPresent());
        assertTrue(manager.status().stream().anyMatch(line -> line.equals("Failure: step s: the raider escaped")));
        assertTrue(stage.announcements().contains(
                "[KEPT] The battlefield stays for inspection until the next scenario starts."
                        + " /voidcraftdev scenario stop removes it now."));
    }

    @Test
    void failuresFromOutcomesRefusalsAndBugsAllEndTheRunWithAReason() {
        assertFailure(r -> StepOutcome.fail("no rounds left"), "step s: no rounds left");
        assertFailure(r -> {
            throw new ScenarioException("the gunner has no contact");
        }, "step s: the gunner has no contact");
        assertFailure(r -> {
            throw new IllegalStateException("broken");
        }, "step s: IllegalStateException: broken");
        assertFailure(r -> StepOutcome.goTo("nowhere"), "step s: no step labelled nowhere");
    }

    @Test
    void goToLoopsUntilTheConditionHolds() {
        int[] volleys = {0};
        ScenarioManager manager = manager(script("loop", run -> List.of(
                ScenarioStep.act(ScenarioLifecycle.RUNNING, "volley", "fire", r -> volleys[0]++),
                ScenarioStep.of(ScenarioLifecycle.RUNNING, "assess", "assess", 10, r -> { },
                        r -> volleys[0] < 3 ? StepOutcome.goTo("volley") : StepOutcome.DONE, r -> ""))));
        manager.start("loop", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 10, () -> run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle());
        assertEquals(3, volleys[0]);
    }

    @Test
    void aTickFinishesAtMostSixteenSteps() {
        ScenarioManager manager = manager(script("many", run -> {
            List<ScenarioStep> steps = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "s" + i, "instant", r -> { }));
            }
            return steps;
        }));
        manager.start("many", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.step(manager); // SETUP -> READY: no setup steps
        harness.step(manager);
        assertEquals("s16", run.currentStep().orElseThrow().label());
        harness.step(manager);
        assertEquals("s32", run.currentStep().orElseThrow().label());
        harness.step(manager);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle());
    }

    @Test
    void aMonitorThatThrowsIsDroppedAndTheRunGoesOn() {
        int[] calls = {0};
        ScenarioManager manager = manager(script("monitor", run -> {
            run.monitor(r -> {
                calls[0]++;
                throw new IllegalStateException("narrator bug");
            });
            return List.of(ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "three ticks", 10,
                    r -> r.stepElapsedTicks() >= 3, r -> ""));
        }));
        manager.start("monitor", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20, () -> run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle());
        assertEquals(1, calls[0]);
    }

    @Test
    void malformedScriptsAreRefusedBeforeAnythingIsBuilt() {
        ScenarioStep setup = ScenarioStep.act(ScenarioLifecycle.SETUP, "a", "a", r -> { });
        ScenarioStep running = ScenarioStep.act(ScenarioLifecycle.RUNNING, "b", "b", r -> { });
        assertThrows(IllegalStateException.class,
                () -> manager(script("dupe", run -> List.of(setup, setup))).start("dupe", request()));
        assertThrows(IllegalStateException.class,
                () -> manager(script("order", run -> List.of(running, setup))).start("order", request()));
        assertThrows(IllegalStateException.class,
                () -> manager(script("empty", run -> List.of())).start("empty", request()));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioStep("x", "x", ScenarioLifecycle.RUNNING,
                ScenarioStep.MAX_TIMEOUT_TICKS + 1, r -> { }, r -> StepOutcome.DONE, r -> "", false));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioStep("x", "x", ScenarioLifecycle.COMPLETED,
                1, r -> { }, r -> StepOutcome.DONE, r -> "", false));
    }

    @Test
    void theRegistryRefusesReservedDuplicateAndMalformedNames() {
        ScenarioRegistry registry = new ScenarioRegistry().register(script("dogfight", run -> List.of()));
        assertThrows(IllegalArgumentException.class, () -> registry.register(script("dogfight", run -> List.of())));
        for (String bad : List.of("stop", "list", "status", "Dogfight", "x", "has space", "-lead")) {
            assertThrows(IllegalArgumentException.class, () -> registry.register(script(bad, run -> List.of())), bad);
        }
        assertEquals(List.of("dogfight", "ambush", "damage-control", "shield-stress", "sandbox", "fleet",
                "tactical", "tactical-range", "scaleprobe", "tow", "towline", "pushoff", "bringin", "towline-watch",
                "pushoff-watch", "bringin-watch", "solo", "halcyon-flight", "halcyon-flight-2"),
                ScenarioCatalog.builtIn().all().stream().map(ScenarioDefinition::id).toList());
    }

    @Test
    void oneBattlefieldAtATimeAndUnknownNamesAreRefused() {
        ScenarioManager manager = manager(waitsForever("hold"));
        assertThrows(ScenarioException.class, () -> manager.start("nothing", request()));
        manager.start("hold", request());
        ScenarioException refused = assertThrows(ScenarioException.class, () -> manager.start("hold", request()));
        assertTrue(refused.getMessage().contains("scenario stop first"), refused.getMessage());
    }

    /**
     * 2027-01-01: TOW LINE had COMPLETED, and chase-fly was refused after the owner had been through the picker. A
     * start while the held run is over stops it by its ordinary stop, says so in one line, and starts the next.
     */
    @Test
    void aFinishedScenarioIsClearedByTheNextStart() {
        List<String> released = new ArrayList<>();
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(script("done", run -> List.of(ScenarioBuild.survey(),
                        ScenarioStep.act(ScenarioLifecycle.SETUP, "take", "take", r -> {
                            r.context().resources().hold("pad", () -> released.add("pad"));
                            r.context().addShip(new ScenarioShip("Hull", new dev.voidcraft.model.ship.ShipKey(9_998L),
                                    new dev.voidcraft.model.space.BlockCell(0, 0, 0)));
                        }),
                        ScenarioStep.act(ScenarioLifecycle.RUNNING, "end", "end", r -> r.outcome("done")))))
                .register(waitsForever("next")), harness.systems, stage);
        manager.start("done", request());
        ScenarioRun first = manager.active().orElseThrow();
        harness.runUntil(manager, 50, () -> first.lifecycle() == ScenarioLifecycle.COMPLETED);
        assertEquals(ScenarioLifecycle.COMPLETED, first.lifecycle());
        assertEquals("creative", stage.gameModeOf(PLAYER), "the finished run still holds the battlefield");
        assertTrue(manager.startRefusal("next").isEmpty(), "a finished run refuses nothing");

        List<String> lines = manager.start("next", request());

        assertEquals(ScenarioLifecycle.CLEANED, first.lifecycle());
        assertEquals(List.of("pad"), released, "given back once, by its ordinary stop");
        assertEquals("Cleared the finished DONE (COMPLETED) first: crew stood down, ships, pads, force-loads and the"
                + " observer returned.", lines.get(0));
        assertEquals("Starting scenario: NEXT", lines.get(1));
        ScenarioRun second = manager.active().orElseThrow();
        assertEquals("next", second.definition().id());
        assertEquals(List.of("observer game mode (survival)"), second.context().resources().descriptions(),
                "the next run secured the game mode the first gave back, not the first one's creative");
        manager.stop();
        assertEquals("survival", stage.gameModeOf(PLAYER));
    }

    /**
     * A finished run that carried its player to space (a chase, an ambush) puts them back where they stood when it is
     * cleared: the next run is staged where they stand then, as it is after an ordinary stop, not in the space they
     * were asked from a moment before.
     */
    @Test
    void theNextIsStagedWhereTheClearedRunPutItsPlayerBack() {
        dev.voidcraft.model.space.DimensionKey space = new dev.voidcraft.model.space.DimensionKey("voidcraft",
                "space");
        WorldPoint home = new WorldPoint(40.5, FakeScenarioStage.SURFACE_Y + 1, -12.5);
        WorldPoint aboard = new WorldPoint(5_000.5, 128, 5_000.5);
        stage.walk(PLAYER, home);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(script("carry", run -> List.of(
                        ScenarioStep.act(ScenarioLifecycle.SETUP, "carry", "carry him to space", r -> {
                            var from = r.context().stage().boardPlayerAcross(PLAYER, space, aboard, aboard)
                                    .orElseThrow();
                            r.context().resources().hold("carried", () -> r.context().stage()
                                    .returnPlayerAcross(from));
                        }),
                        ScenarioStep.act(ScenarioLifecycle.RUNNING, "end", "end", r -> r.outcome("done")))))
                .register(waitsForever("next")), harness.systems, stage);
        manager.start("carry", new ScenarioStartRequest(FakeShipWorld.OVERWORLD, home, 0f, Optional.of(PLAYER)));
        ScenarioRun first = manager.active().orElseThrow();
        harness.runUntil(manager, 50, () -> first.lifecycle() == ScenarioLifecycle.COMPLETED);
        assertEquals(space, stage.dimensionOf(PLAYER), "the finished chase still holds him in space");

        // Asked from where he stands, as /voidcraftdev scenario next is.
        manager.start("next", new ScenarioStartRequest(space, aboard, 0f, Optional.of(PLAYER)));

        assertEquals(FakeShipWorld.OVERWORLD, stage.dimensionOf(PLAYER), "the clearing put him back");
        ScenarioStartRequest staged = manager.active().orElseThrow().context().request();
        assertEquals(FakeShipWorld.OVERWORLD, staged.dimension(), "staged where he was put back");
        assertEquals(home, staged.origin());
        manager.stop();

        // Coordinates he typed himself are his: they are not moved.
        stage.walk(PLAYER, home);
        manager.start("carry", new ScenarioStartRequest(FakeShipWorld.OVERWORLD, home, 0f, Optional.of(PLAYER)));
        ScenarioRun again = manager.active().orElseThrow();
        harness.runUntil(manager, 50, () -> again.lifecycle() == ScenarioLifecycle.COMPLETED);
        WorldPoint typed = new WorldPoint(900.5, 64, 900.5);
        manager.start("next", new ScenarioStartRequest(space, typed, 0f, Optional.of(PLAYER)));
        ScenarioStartRequest asked = manager.active().orElseThrow().context().request();
        assertEquals(space, asked.dimension());
        assertEquals(typed, asked.origin());
    }

    /** A run still SETUP or RUNNING refuses, by the words a picker is never opened past. */
    @Test
    void aScenarioStillGoingRefusesTheNext() {
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(waitsForever("hold"))
                .register(waitsForever("other")), harness.systems, stage);
        manager.start("hold", request());
        ScenarioRun run = manager.active().orElseThrow();
        assertEquals(ScenarioLifecycle.SETUP, run.lifecycle());
        assertTrue(manager.startRefusal("other").orElseThrow().contains("is SETUP and holds the battlefield"));
        harness.runUntil(manager, 10, () -> run.lifecycle() == ScenarioLifecycle.RUNNING);
        String refusal = manager.startRefusal("other").orElseThrow();
        assertTrue(refusal.contains("is RUNNING and holds the battlefield; /voidcraftdev scenario stop first"),
                refusal);
        ScenarioException refused = assertThrows(ScenarioException.class, () -> manager.start("other", request()));
        assertEquals(refusal, refused.getMessage());
        assertEquals(run, manager.active().orElseThrow(), "nothing of it was stopped");
        assertTrue(manager.startRefusal("nothing").orElseThrow().startsWith("no scenario called nothing"));
    }

    @Test
    void stopCancelsGivesBackEverythingNewestFirstAndReportsWhatFailed() {
        List<String> released = new ArrayList<>();
        ScenarioManager manager = manager(script("held", run -> List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "take", "take things", r -> {
                    r.context().resources().hold("pad", () -> released.add("pad"));
                    r.context().resources().hold("ship", () -> {
                        released.add("ship");
                        throw new IllegalStateException("the engine refused");
                    });
                    r.context().resources().hold("camera", () -> released.add("camera"));
                }),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("held", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.step(manager);
        harness.step(manager);

        List<String> lines = manager.stop();

        assertEquals(List.of("camera", "ship", "pad"), released, "newest first, and past a failure");
        assertEquals(ScenarioLifecycle.CLEANED, run.lifecycle());
        assertEquals("stopped by /voidcraftdev scenario stop", run.failure());
        assertTrue(lines.contains("  ship: the engine refused"), lines.toString());
        assertTrue(manager.active().isEmpty());
        assertTrue(manager.stop().get(0).contains("last cleanup: ship: the engine refused"));
    }

    @Test
    void aStoppedScenarioCanBeStartedAgainWithAFreshRunAndScope() {
        ScenarioManager manager = manager(waitsForever("again"));
        manager.start("again", request());
        ScenarioContext first = manager.active().orElseThrow().context();
        harness.step(manager);
        manager.stop();
        manager.start("again", request());
        ScenarioContext second = manager.active().orElseThrow().context();

        assertEquals(1, first.runNumber());
        assertEquals(2, second.runNumber());
        assertNotEquals(first.scope(), second.scope());
        assertEquals(List.of("observer game mode (survival)"), second.resources().descriptions(),
                "only the fresh run's own observer-securing hold, taken at start()");
        assertTrue(second.crew().seats().isEmpty());
        assertEquals(ScenarioLifecycle.SETUP, manager.active().orElseThrow().lifecycle());
    }

    @Test
    void statusNamesTheStepBeingWaitedOnAndItsWatchdog() {
        ScenarioManager manager = manager(waitsForever("watched"));
        assertEquals(List.of("no scenario is running; /voidcraftdev scenario list"), manager.status());
        manager.start("watched", request());
        for (int i = 0; i < 4; i++) {
            harness.step(manager);
        }
        List<String> status = manager.status();
        assertTrue(status.get(0).startsWith("Scenario WATCHED (watched, run 1): RUNNING"), status.get(0));
        assertTrue(status.stream().anyMatch(line ->
                line.matches("Waiting on: wait - the heat death \\(\\d+/6000 ticks\\)")),
                status.toString());
        assertTrue(status.stream().anyMatch(line -> line.startsWith("Cost: ")), status.toString());
    }

    @Test
    void shutdownCleansUpWhateverIsRunning() {
        boolean[] released = {false};
        ScenarioManager manager = manager(script("shutdown", run -> List.of(
                ScenarioStep.act(ScenarioLifecycle.SETUP, "take", "take", r ->
                        r.context().resources().hold("forceload", () -> released[0] = true)),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("shutdown", request());
        harness.step(manager);
        manager.shutdown();
        assertTrue(released[0]);
        assertTrue(manager.active().isEmpty());
    }

    @Test
    void theSurveyWaitsForItsChunksAndLeavesTheOperatorsForceLoadsAlone() {
        int[] first = ArenaSurveyor.candidates(request(), new ArenaPlan(-8, 8, -8, 8, 16)).get(0);
        int chunkX = first[0] >> 4;
        int chunkZ = first[1] >> 4;
        stage.unload(chunkX, chunkZ);
        stage.operatorForces(chunkX + 1, chunkZ);
        ScenarioManager manager = manager(script("survey", run -> List.of(ScenarioBuild.survey(),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("survey", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20, () -> run.context().site().isPresent());

        ArenaSite site = run.context().site().orElseThrow();
        assertEquals(first[0], site.originX(), "the unloaded candidate was loaded and judged, not skipped");
        assertTrue(stage.forcedChunks() > 0);
        manager.stop();
        assertEquals(0, stage.forcedChunks());
        assertTrue(stage.operatorChunkStillForced(chunkX + 1, chunkZ), "a chunk the operator forced stays forced");
    }

    @Test
    void theSurveyLoadsItsArenaInTheBackgroundAndJudgesItOnlyOnceItIsThere() {
        // Task #54: forcing an arena of thousands of chunks at once stalled one tick for 8 to 11 s.
        int[] first = ArenaSurveyor.candidates(request(), new ArenaPlan(-8, 8, -8, 8, 16)).get(0);
        stage.unload(first[0] >> 4, first[1] >> 4);
        stage.loadsInBackgroundAfter(5);
        ScenarioManager manager = manager(script("survey", run -> List.of(ScenarioBuild.survey(),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("survey", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 40, () -> run.context().site().isPresent());

        assertTrue(stage.forcedInBackground() > 0, "the arena was forced in the background");
        ArenaSite site = run.context().site().orElseThrow();
        assertEquals(first[0], site.originX(), "the slow candidate was waited for and judged, not refused");
        manager.stop();
        assertEquals(0, stage.forcedChunks());
    }

    @Test
    void stopSaysSoWhenAShipWouldNotDeleteOrTheObserverIsOffline() {
        ScenarioManager manager = manager(script("stuck-ship", run -> {
            List<ScenarioStep> steps = new ArrayList<>();
            steps.add(ScenarioBuild.survey());
            steps.add(ScenarioBuild.watch("watch", r -> new WorldPoint(0, 90, 0), r -> new WorldPoint(0, 64, 40)));
            steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, "Raider A", r -> r.context().requireSite().cell(0,
                    1, 0),
                    (r, ship) -> ship.plateCentre(),
                    (r, ship) -> new Blueprint().set(new dev.voidcraft.model.space.BlockCell(0, 1, 0),
                            FakeScenarioStage.STONE),
                    ScenarioBuild.fitted(List.of())));
            steps.add(ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""));
            return steps;
        }));
        manager.start("stuck-ship", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 200, () -> run.lifecycle() == ScenarioLifecycle.RUNNING);
        ScenarioShip ship = run.context().ship("Raider A");
        assertEquals("voidcraft-scenario-1-stuck-ship-raider-a", stage.nameOf(ship.key()), "a slug the engine accepts");
        assertTrue(stage.observerMoved(PLAYER));

        stage.refuseDeletion(ship.key());
        stage.goOffline(PLAYER);
        List<String> lines = manager.stop();

        assertTrue(lines.stream().anyMatch(line -> line.contains("still present after /vs delete")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("the observer is offline")), lines.toString());
        assertTrue(lines.stream().noneMatch(line -> line.startsWith("Cleanup complete")), lines.toString());
        stage.comeOnline(PLAYER);
        assertTrue(!stage.observerMoved(PLAYER), "put back when they rejoin");
    }

    @Test
    void securedGameModeSurvivesADisconnectAndIsRestoredOnRejoin() {
        ScenarioManager manager = manager(script("secured", run -> List.of(ScenarioBuild.survey(),
                ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "forever", 100, r -> false, r -> ""))));
        manager.start("secured", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20, () -> run.context().site().isPresent());
        assertEquals("creative", stage.gameModeOf(PLAYER));
        assertTrue(stage.observerGuarded(PLAYER));

        stage.goOffline(PLAYER);
        List<String> lines = manager.stop();
        assertTrue(lines.stream().anyMatch(line -> line.contains("the observer is offline")), lines.toString());
        assertTrue(lines.stream().noneMatch(line -> line.startsWith("Cleanup complete")),
                "an offline observer's deferred restore must be reported, not claimed complete: " + lines);
        assertEquals("creative", stage.gameModeOf(PLAYER), "still creative: put back only when they rejoin");
        assertTrue(!stage.observerGuarded(PLAYER), "the guard lifts immediately even though they are offline");

        stage.comeOnline(PLAYER);
        assertEquals("survival", stage.gameModeOf(PLAYER), "put back on rejoin");
    }

    private void assertFailure(Function<ScenarioRun, StepOutcome> poll, String expected) {
        ScenarioManager manager = manager(script("fails", run -> List.of(
                ScenarioStep.of(ScenarioLifecycle.RUNNING, "s", "s", 10, r -> { }, poll, r -> ""))));
        manager.start("fails", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 5, () -> !run.lifecycle().advancing());
        assertEquals(ScenarioLifecycle.CLEANED, run.lifecycle(), "nothing was built, so it cleaned itself up");
        assertEquals(expected, run.failure());
        assertTrue(stage.announcements().stream().anyMatch(line -> line.equals("[FAILS] FAILED at " + expected)));
    }

    private ScenarioManager manager(ScenarioDefinition definition) {
        return new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems, stage);
    }

    private static ScenarioStartRequest request() {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER));
    }

    private static ScenarioDefinition waitsForever(String id) {
        return script(id, run -> List.of(ScenarioStep.await(ScenarioLifecycle.RUNNING, "wait", "the heat death",
                ScenarioStep.MAX_TIMEOUT_TICKS, r -> false, r -> "")));
    }

    private static ScenarioDefinition script(String id, Function<ScenarioRun, List<ScenarioStep>> steps) {
        return new ScenarioDefinition() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return id.toUpperCase(java.util.Locale.ROOT);
            }

            @Override
            public String summary() {
                return "a framework test";
            }

            @Override
            public ArenaPlan arena() {
                return new ArenaPlan(-8, 8, -8, 8, 16);
            }

            @Override
            public List<ScenarioStep> script(ScenarioRun run) {
                return steps.apply(run);
            }
        };
    }
}
