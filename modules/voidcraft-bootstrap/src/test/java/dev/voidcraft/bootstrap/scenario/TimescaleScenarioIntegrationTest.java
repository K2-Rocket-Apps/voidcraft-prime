package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.application.time.SimulationTimescale;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0059's in-process proof: the one-command scenarios fought under the developer timescale, with
 * the clock gating the whole pipeline exactly as {@code VoidcraftBootstrap} does.
 *
 * <p>Two physics models, deliberately. Held to the step, nothing runs on a skipped tick, so a
 * slowed fight must be the 1.0 fight exactly — the same beats at the same Voidcraft ticks. That
 * pins the gating itself: under every scale and every change of scale, the pipeline runs each step
 * once, never twice and never not at all. (In-process a skipped tick takes no wall time, so this
 * cannot catch a system that reads the wall clock; the live run is what measures wall time.) In
 * real time, the fake physics integrates the held actuator frame on every server tick as Valkyrien
 * Skies does, which is what a live server actually runs: a helm burn held for more server ticks can
 * leave the hull somewhere else, so that fight may differ in how many volleys it takes, and must
 * still reach the same verdict through the production systems.
 *
 * <p>Every server tick also checks ADR-0059 D2: {@code clock.simulationTick(serverTick)} — the stamp
 * a console takes between steps — is the tick the pipeline's next step will run at.
 */
class TimescaleScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000059");
    private static final int MAX_SERVER_TICKS = 60_000;

    @Test
    @DisplayName("at 1.0 the clock-gated loop fights the dogfight exactly as the ungated harness does")
    void normalScaleIsUnchanged() {
        Fight ungated = Fight.start(DogfightScenario::new);
        ungated.harness.runUntil(ungated.manager, 12_000, () -> ungated.run.lifecycle().ended());

        Fight gated = Fight.start(DogfightScenario::new);
        gated.fight(Map.of(), true);

        assertEquals(ScenarioLifecycle.COMPLETED, gated.run.lifecycle(), gated.run.failure());
        assertEquals(gated.serverTicks, gated.steps, "at 1.0 every server tick is a step");
        assertEquals(ungated.run.elapsedTicks(), gated.run.elapsedTicks());
        assertEquals(ungated.run.outcome(), gated.run.outcome());
        assertEquals(ungated.stage.announcements(), gated.stage.announcements(),
                "the same beats, at the same ticks");
    }

    @Test
    @DisplayName("0.25 is the 1.0 dogfight exactly, over four times the server ticks, when hull motion is held")
    void quarterSpeedIsTheSameFight() {
        Fight normal = Fight.start(DogfightScenario::new);
        normal.fight(Map.of(), false);
        Fight quarter = Fight.start(DogfightScenario::new);
        quarter.fight(Map.of(0L, "0.25"), false);

        System.out.printf("dogfight, hull motion held: 1.0x %d server ticks; 0.25x %d server ticks (%d steps)%n",
                normal.serverTicks, quarter.serverTicks, quarter.steps);
        assertEquals(ScenarioLifecycle.COMPLETED, quarter.run.lifecycle(), quarter.run.failure());
        assertEquals(normal.labels, quarter.labels, "the same steps, in the same order, none lost or repeated");
        assertEquals(normal.stage.announcements(), quarter.stage.announcements(),
                "every beat, at the same Voidcraft tick");
        assertEquals(normal.run.outcome(), quarter.run.outcome());
        assertEquals(normal.steps, quarter.steps);
        assertEquals(4 * normal.serverTicks, quarter.serverTicks, "exactly four server ticks per step");
    }

    @Test
    @DisplayName("0.25 with real-time hull motion reaches the same verdict through the production systems")
    void quarterSpeedWithRealTimeHullMotion() {
        Fight normal = Fight.start(DogfightScenario::new);
        normal.fight(Map.of(), true);
        Fight quarter = Fight.start(DogfightScenario::new);
        quarter.fight(Map.of(0L, "0.25"), true);

        System.out.printf("dogfight, real-time hull motion: 1.0x %d server ticks; 0.25x %d server ticks "
                + "(%d steps)%n", normal.serverTicks, quarter.serverTicks, quarter.steps);
        System.out.println("1.0x steps:  " + normal.labels);
        System.out.println("0.25x steps: " + quarter.labels);
        assertEquals(ScenarioLifecycle.COMPLETED, quarter.run.lifecycle(),
                quarter.run.failure() + "\n" + String.join("\n", quarter.stage.announcements()));
        assertTrue(quarter.run.outcome().contains("Raider DISABLED"), quarter.run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(quarter.stage, "Resolute: at rest after the burn",
                "Raider PORT shield COLLAPSED", "thruster(s) POWER_STARVED",
                "damage control repaired conduit", "Resolute: power restored - every thruster is fed again",
                "power generator destroyed (0 left)", "Fire REJECTED INSUFFICIENT_RESOURCE",
                "Launch - refused at the console, NO_DESIGNATION");
        // Up to the finishing volleys the script is fixed; how many volleys the raider takes
        // depends on where the burn left the Resolute, which real-time hull motion changes.
        int firstVolley = normal.labels.indexOf("volley-beam");
        assertEquals(normal.labels.subList(0, firstVolley), quarter.labels.subList(0, firstVolley));
        assertEquals("outcome", quarter.labels.get(quarter.labels.size() - 1));
        assertEquals(quarter.serverTicks / 4, quarter.steps, "exactly one step per four server ticks");
        assertTrue(quarter.serverTicks >= 2 * normal.serverTicks,
                "0.25x took " + quarter.serverTicks + " server ticks against " + normal.serverTicks);
    }

    @Test
    @DisplayName("0.1 with real-time hull motion, ten physics ticks per step against a ring of eight, still wins")
    void tenthSpeedWithRealTimeHullMotion() {
        Fight tenth = Fight.start(DogfightScenario::new);
        tenth.fight(Map.of(0L, "0.1"), true);

        System.out.printf("dogfight, real-time hull motion: 0.1x %d server ticks (%d steps)%n",
                tenth.serverTicks, tenth.steps);
        assertEquals(ScenarioLifecycle.COMPLETED, tenth.run.lifecycle(),
                tenth.run.failure() + "\n" + String.join("\n", tenth.stage.announcements()));
        assertTrue(tenth.run.outcome().contains("Raider DISABLED"), tenth.run.outcome());
        assertEquals(tenth.serverTicks / 10, tenth.steps);
    }

    @Test
    @DisplayName("changing the scale mid-fight loses and repeats no step, and stop still cleans up")
    void runtimeChangesAndCleanup() {
        Fight normal = Fight.start(DogfightScenario::new);
        normal.fight(Map.of(), false);

        Fight changing = Fight.start(DogfightScenario::new);
        changing.fight(Map.of(0L, "0.25", 900L, "1", 1_800L, "0.5", 2_600L, "0.1", 3_400L, "0.333", 4_200L, "1"),
                false);
        assertEquals(ScenarioLifecycle.COMPLETED, changing.run.lifecycle(), changing.run.failure());
        assertEquals(normal.labels, changing.labels);
        assertEquals(normal.stage.announcements(), changing.stage.announcements());
        assertEquals(normal.steps, changing.steps, "not one step lost or repeated across five changes");
        assertEquals(changing.serverTicks, changing.steps + changing.clock.skipped());

        List<CrewSeat> seats = changing.run.context().crew().seats();
        changing.manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(changing.harness, changing.stage, seats, PLAYER);

        // A second run on the same server, still slowed, stands up and is stopped cleanly.
        changing.clock.set(SimulationTimescale.parse("0.5"));
        changing.manager.start("dogfight", request());
        ScenarioRun second = changing.manager.active().orElseThrow();
        for (int i = 0; i < 4_000 && !(second.lifecycle() == ScenarioLifecycle.RUNNING
                && second.context().ships().size() == 2); i++) {
            changing.harness.serverTick(changing.manager, changing.clock, true);
        }
        assertEquals(ScenarioLifecycle.RUNNING, second.lifecycle(), second.failure());
        List<CrewSeat> secondSeats = second.context().crew().seats();
        changing.manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(changing.harness, changing.stage, secondSeats, PLAYER);
    }

    @Test
    @DisplayName("the ambush and damage-control reach the same outcome at 0.5, by the same steps where nothing moves")
    void otherScenariosAtHalfSpeed() {
        for (Supplier<ScenarioDefinition> scenario : List.<Supplier<ScenarioDefinition>>of(
                AmbushScenario::new, DamageControlScenario::new)) {
            Fight normal = Fight.start(scenario);
            normal.fight(Map.of(), true);
            Fight half = Fight.start(scenario);
            half.fight(Map.of(0L, "0.5"), true);
            String name = normal.run.definition().id();
            System.out.printf("%s: 1.0x %d server ticks; 0.5x %d server ticks (%d steps)%n",
                    name, normal.serverTicks, half.serverTicks, half.steps);
            assertEquals(ScenarioLifecycle.COMPLETED, normal.run.lifecycle(), name + ": " + normal.run.failure());
            assertEquals(ScenarioLifecycle.COMPLETED, half.run.lifecycle(), name + ": " + half.run.failure());
            if (definition(normal) instanceof AmbushScenario) {
                // Up to her first turn onto Raider B nothing moves, and the two runs are step for step the same.
                // From then on she turns under the raiders' fire: her hull moves in real time (ADR-0059 slows
                // Voidcraft's simulation, not Valkyrien Skies' motion) while the raiders fire on the simulation's
                // clock, so at 0.5 a turn takes half the simulation ticks and draws fewer rounds, and the number of
                // salvos it then takes is not the same. The verdict is.
                assertEquals(untilFirstTurn(normal.labels), untilFirstTurn(half.labels), name);
            } else {
                assertEquals(normal.labels, half.labels, name);
            }
            assertEquals(outcomeHead(normal.run.outcome()), outcomeHead(half.run.outcome()), name);
            assertEquals(half.serverTicks / 2, half.steps, name);
        }
    }

    private static ScenarioDefinition definition(Fight fight) {
        return fight.run.definition();
    }

    /** The steps up to and including the ambush's first turn onto Raider B. */
    private static List<String> untilFirstTurn(List<String> labels) {
        int turn = labels.indexOf("warden-bears-on-b");
        assertTrue(turn >= 0, "she turned onto Raider B: " + labels);
        return labels.subList(0, turn + 1);
    }

    /** The verdict before its first comma, which is where tick-dependent detail begins. */
    private static String outcomeHead(String outcome) {
        int comma = outcome.indexOf(',');
        return comma < 0 ? outcome : outcome.substring(0, comma);
    }

    private static ScenarioStartRequest request() {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER));
    }

    /** One scenario on its own harness, driven one server tick at a time through a clock. */
    private static final class Fight {
        final ScenarioHarness harness = new ScenarioHarness();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final SimulationClock clock = new SimulationClock();
        final ScenarioManager manager;
        final ScenarioRun run;
        final List<String> labels = new ArrayList<>();
        /** The server tick counter the clock was created beside, so D2's translation is exercised. */
        final long serverTickAtStart;
        long serverTicks;
        long steps;

        private Fight(ScenarioDefinition definition) {
            if (definition instanceof AmbushScenario) {
                // It is fought in space, where her torque turns her and nothing brakes her drift.
                AmbushScenarioIntegrationTest.Fight.space(harness);
            }
            manager = new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems, stage);
            harness.step(null);
            manager.start(definition.id(), request());
            run = manager.active().orElseThrow();
            serverTickAtStart = harness.tick().tick();
        }

        static Fight start(Supplier<? extends ScenarioDefinition> definition) {
            return new Fight(definition.get());
        }

        /**
         * Runs to an end, applying each scheduled scale on the server tick it names.
         *
         * @param schedule server tick (counted from the start) to the scale typed at it
         * @param hullMotionInRealTime see {@link ScenarioHarness#serverTick}
         */
        void fight(Map<Long, String> schedule, boolean hullMotionInRealTime) {
            while (!run.lifecycle().ended() && serverTicks < MAX_SERVER_TICKS) {
                String scale = schedule.get(serverTicks);
                if (scale != null) {
                    clock.set(SimulationTimescale.parse(scale));
                }
                TickStamp before = harness.tick();
                long elapsedBefore = run.elapsedTicks();
                long stepElapsedBefore = run.stepElapsedTicks();
                boolean stepped = harness.serverTick(manager, clock, hullMotionInRealTime);
                serverTicks++;
                if (stepped) {
                    steps++;
                    assertEquals(before.next(), harness.tick(), "a step advances the Voidcraft tick by one");
                } else {
                    assertEquals(before, harness.tick(), "a skipped tick does not advance the Voidcraft tick");
                    assertEquals(elapsedBefore, run.elapsedTicks(), "nor the scenario's clock");
                    assertEquals(stepElapsedBefore, run.stepElapsedTicks(), "nor its step watchdog");
                }
                assertEquals(harness.tick().tick(), clock.simulationTick(serverTickAtStart + serverTicks),
                        "a stamp taken now is the tick the next step runs at");
                run.currentStep().map(ScenarioStep::label).ifPresent(label -> {
                    if (labels.isEmpty() || !labels.get(labels.size() - 1).equals(label)) {
                        labels.add(label);
                    }
                });
            }
        }
    }
}
