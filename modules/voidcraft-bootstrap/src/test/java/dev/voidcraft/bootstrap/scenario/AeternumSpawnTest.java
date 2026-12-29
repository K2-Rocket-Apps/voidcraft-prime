package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The owner's session of 28 December 2026: {@code ship spawn aeternum} failed at {@code aeternum-cores}, every core
 * RUNNING at its coolable line and the step still waiting when its watchdog ran out. Spawned alone here, she must
 * pass that step and stand.
 */
class AeternumSpawnTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000002601");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);

    @Test
    void theAeternumSpawnedAloneCapsHerCoresAndStands() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        harness.spawns = spawns;
        harness.step(null);
        List<String> told = spawns.spawn("aeternum", FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
        assertTrue(told.get(0).startsWith("Spawning the "), told.toString());
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(null, 20_000, () -> spawns.built(number) || spawns.count() == 0);
        String transcript = String.join("\n", stage.announcements());
        assertTrue(spawns.built(number), "she was built: " + spawns.spawned() + "\n" + transcript);
        assertFalse(transcript.contains("timed out"), transcript);
        ScenarioShip ship = spawns.ship(number).orElseThrow();
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        assertEquals(24, read.generators(ship.key()).size(), "her 24 cores");
        read.generators(ship.key()).forEach(core -> assertEquals(ComponentGrade.STRATEGIC, core.grade()));
        read.reactors(ship.key()).values().forEach(status -> {
            assertEquals(ReactorMode.RUNNING, status.state().mode(), status.state().toString());
            assertEquals(status.profile().coolableWatts(), status.state().targetWatts(),
                    "a strategic core is held at its coolable line: " + status.state());
            // A core capped at exactly its line sheds what it makes, so heat it gathered before the cap never goes:
            // the owner's 28 December build waited on such a core until the step timed out.
            // While the ceilings ramp together a little spills over a line; it must stay far below any alarm.
            int margin = status.profile().warningHeat() / 100;
            assertTrue(status.state().heat() < margin,
                    "no core gathers heat while she is built (under " + margin + "): " + status.state());
        });
    }
}
