package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0058: {@code scenario ambush} from one command to a disabled raider, in-process. */
class AmbushScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a058");

    @Test
    void theWardenFightsTwoRaidersAndDisablesOne() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new AmbushScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("ambush", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("Raider B DISABLED"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(stage, "AMBUSH LANDED: Warden hit by Raider A",
                "Warden: target LOCKED on Raider A", "Warden: TARGET CHANGE - Raider A to Raider B",
                        "Warden: target LOCKED on Raider B", "power generator destroyed (0 left)",
                                "Launch - refused at the console, NO_DESIGNATION");

        java.util.List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }
}
