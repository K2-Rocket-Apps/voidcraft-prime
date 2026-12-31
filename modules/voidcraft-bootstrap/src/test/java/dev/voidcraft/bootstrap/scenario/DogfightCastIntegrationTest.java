package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0138's dogfight casts: {@code /voidcraftdev scenario dogfight cast ...} with ships other than the Resolute and
 * the Raider, fought from one command to an outcome on the world {@link DogfightScenarioIntegrationTest} fights in.
 * Every ship a dogfight role offers is in at least one cast here.
 *
 * <p>The fight was designed for its two written hulls, so another cast is held to the engagement — both crews find
 * each other, lock and fire, the fighter flies and fights on — and its outcome is named: the opponent DISABLED, or
 * the fight UNDECIDED with what each side still has.
 */
class DogfightCastIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000136");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "fighter=endeavour",
        "fighter=strake",
        "opponent=resolute",
        "opponent=endeavour",
        "opponent=strake",
        "fighter=endeavour opponent=strake",
    })
    void theCastFightsFromOneCommandToANamedOutcome(String assignments) {
        Map<String, String> cast = TowCastIntegrationTest.cast(assignments);
        ScenarioHarness harness = TowOnTheGroundTest.onTheGround();
        harness.world.integrateRotation(true);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new DogfightScenario()),
                harness.systems, stage);
        harness.step(null);

        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.empty(), cast));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(assignments + "\n" + transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("DISABLED") || run.outcome().startsWith("DOGFIGHT UNDECIDED"),
                run.outcome());
        List<String> names = DogfightScenario.Cast.of(run).names();
        // The burn is flown, or told: the Strake's Helm alone does not move her off a pad's friction.
        assertTrue(stage.announcements().stream().anyMatch(line -> line.contains(names.get(0)
                + ": at rest after the burn") || line.contains("not done: " + names.get(0) + "'s pilot to fly a Helm"
                        + " burn")), transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, names.get(1) + " arrived",
                "Sensors: " + names.get(0) + " resolved " + names.get(1) + " to DEEP",
                names.get(0) + ": target LOCKED on " + names.get(1), names.get(0) + ": volley 1");

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }

    /**
     * The Endeavour's four cores are capital since PR #1065, so she offers no cap: her script builds with no cap step
     * for her, rather than throwing while it is written.
     */
    @Test
    void theEndeavourAsOpponentBuilds() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        DogfightScenario dogfight = new DogfightScenario();
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(dogfight), harness.systems,
                stage);
        harness.step(null);
        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.empty(), TowCastIntegrationTest.cast("opponent=endeavour")));
        ScenarioRun run = manager.active().orElseThrow();
        List<ScenarioStep> steps = dogfight.script(run);
        assertFalse(steps.stream().anyMatch(step -> step.label().equals("raider-cores")),
                "no cap step for capital cores");
        assertTrue(steps.stream().anyMatch(step -> step.label().equals("resolute-cores")), "the Resolute is capped");
        manager.stop();
    }
}
