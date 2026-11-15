package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0138's capital dogfight casts: the USS Tempest as the fighter, streamed as the sandbox streams her, with the
 * opponent laid off her bow, level with her bow beam, from one command to a named outcome. A capital test, run by
 * {@code ./gradlew capitalScenarioTest}: her build alone is most of a minute in process.
 */
@Tag("capital")
class DogfightTempestCastTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000c0136");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"fighter=tempest", "fighter=tempest opponent=endeavour"})
    void theTempestFightsFromOneCommandToANamedOutcome(String assignments) {
        CoscoSandbox.plan(HullProfile.TEMPEST).join();
        ScenarioHarness harness = TowOnTheGroundTest.onTheGround();
        harness.world.integrateRotation(true);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new DogfightScenario()),
                harness.systems, stage);
        harness.step(null);

        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.empty(), TowCastIntegrationTest.cast(assignments)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 40_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(assignments + "\n" + transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("DISABLED") || run.outcome().startsWith("DOGFIGHT UNDECIDED"),
                run.outcome());
        List<String> names = DogfightScenario.Cast.of(run).names();
        DogfightScenarioIntegrationTest.assertBeats(stage, HullProfile.TEMPEST.shipKey() + " built:",
                names.get(1) + " arrived", names.get(0) + ": target LOCKED on " + names.get(1),
                names.get(0) + ": volley 1");

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }
}
