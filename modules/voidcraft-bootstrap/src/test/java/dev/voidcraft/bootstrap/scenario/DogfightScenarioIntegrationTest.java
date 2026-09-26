package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0058's in-process proof: {@code /voidcraftdev scenario dogfight} fought from start to outcome
 * on production systems composed over the fake adapter, with nothing but the scenario manager
 * driving it.
 */
class DogfightScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000171");

    @Test
    void theDogfightRunsFromOneCommandToADisabledRaider() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new DogfightScenario()), harness.systems, stage);
        harness.step(null);

        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        int ticks = harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("Raider DISABLED"), run.outcome());
        assertTrue(ticks < 12_000);
    }
}
