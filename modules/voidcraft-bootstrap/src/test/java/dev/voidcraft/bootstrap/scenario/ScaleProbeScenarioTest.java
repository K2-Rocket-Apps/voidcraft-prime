package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code scenario scaleprobe} in-process: a Cosco-shaped hull is streamed into a ship a slab at a time,
 * discovery reads every block of it, and the run reports what it measured before standing.
 */
class ScaleProbeScenarioTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000c05c0");

    @Test
    void aStreamedHullIsBuiltDiscoveredAndMeasured() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new ScaleProbeScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("scaleprobe", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(25)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "SCALEPROBE hull length=150", "Scale Probe built:",
                "SCALEPROBE discovery complete", "SCALEPROBE atmosphere mirror classified", "SCALEPROBE result",
                "SCALEPROBE points bow=");
        ScenarioContext ctx = run.context();
        assertEquals(0L, ctx.systems().build().discoveryPendingCells(ctx.ship(ScaleProbeScenario.PROBE).key()),
                "discovery has read the whole hull");
        assertTrue(ctx.systems().registry().recordsOf(ctx.ship(ScaleProbeScenario.PROBE).key()).size() > 100,
                "the hull's systems were authored from its blocks");

        manager.stop();
        assertEquals(0, stage.forcedChunks(), "every shipyard and arena chunk was released");
    }
}
