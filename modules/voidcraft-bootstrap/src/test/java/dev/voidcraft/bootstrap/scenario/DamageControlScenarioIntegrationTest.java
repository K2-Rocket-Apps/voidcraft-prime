package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0058: {@code scenario damage-control} from one command to the Resolute's recovery, in-process. */
class DamageControlScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a058");

    @Test
    void theResoluteIsCutOffRepairedAndReturnsFire() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new DamageControlScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("damage-control", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("RECOVERED"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(stage, "Raider: target LOCKED on Resolute",
                "Resolute STARBOARD shield COLLAPSED", "thruster(s) POWER_STARVED",
                        "damage control repaired conduit", "repaired thruster(s) firing again under the Helm",
                                "Resolute: RETURNING FIRE");
        // An alert is a quiet beat (ADR-0094): in the run's record and the log, not the player's chat.
        assertTrue(run.beats().stream().anyMatch(beat -> beat.contains("Resolute alert: PROPULSION_OFFLINE")),
                String.join("\n", run.beats()));
        assertTrue(stage.announcements().stream().noneMatch(line -> line.contains(" alert: ")),
                "no alert reached chat:\n" + transcript);

        java.util.List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }
}
