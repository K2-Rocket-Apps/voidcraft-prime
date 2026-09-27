package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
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
        assertEquals("creative", stage.gameModeOf(PLAYER), "secured to Creative as soon as the run starts");
        harness.runUntil(manager, 400, () -> run.context().site().isPresent());
        assertTrue(stage.observerGuarded(PLAYER), "the arena is guarded once it is surveyed");
        assertFalse(stage.observerMoved(PLAYER), "surveying the arena never moves the observer");
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
        assertFalse(stage.observerMoved(PLAYER), "the whole run never moved the observer");

        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().contains("Raider DISABLED"), run.outcome());
        assertBeats(stage, "Resolute: at rest after the burn", "Sensors: Resolute resolved Raider to DEEP",
                "Resolute: target LOCKED on Raider", "Raider STARBOARD shield COLLAPSED",
                "Raider: target LOCKED on Resolute", "thruster(s) POWER_STARVED", "damage control repaired conduit",
                "Resolute: power restored - every thruster is fed again", "power generator destroyed (0 left)",
                "Fire REJECTED INSUFFICIENT_RESOURCE", "Launch - refused at the console, NO_DESIGNATION");

        // Stop gives back everything; a second start from the same server then works.
        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        assertNothingLeft(harness, stage, seats, PLAYER);
        // Deleting a ship retires it, and retirement removes the rounds it had in flight.
        harness.runUntil(manager, 2, () -> false);
        assertEquals(0, harness.projectileRegistry.size(), "no round outlives the stop");

        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun second = manager.active().orElseThrow();
        assertEquals(2, second.context().runNumber());
        harness.runUntil(manager, 1_500, () -> second.lifecycle() == ScenarioLifecycle.RUNNING
                && second.context().ships().size() == 2);
        assertEquals(ScenarioLifecycle.RUNNING, second.lifecycle(), second.failure());
        assertTrue(second.context().crew().seats().stream().allMatch(seat -> second.context().crew().seated(seat)));
        List<CrewSeat> secondSeats = second.context().crew().seats();
        manager.stop();
        assertNothingLeft(harness, stage, secondSeats, PLAYER);
    }

    static void assertBeats(FakeScenarioStage stage, String... fragments) {
        List<String> said = stage.announcements();
        for (String fragment : fragments) {
            assertTrue(said.stream().anyMatch(line -> line.contains(fragment)),
                    "no beat says \"" + fragment + "\"\n" + String.join("\n", said));
        }
    }

    static void assertNothingLeft(
            ScenarioHarness harness, FakeScenarioStage stage, List<CrewSeat> seats, java.util.UUID player) {
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertEquals(0, stage.padsStanding(), "pads");
        assertEquals(0, stage.worldBlocks(), "pad blocks");
        assertEquals(0, stage.liveShips(), "ships");
        assertFalse(stage.observerMoved(player), "the observer is back where they were");
        assertEquals("survival", stage.gameModeOf(player), "the observer's game mode is back to survival");
        assertFalse(stage.observerGuarded(player), "the ship guard is lifted");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        assertEquals(0, harness.protection.scoped().size(), "scoped damage claims");
        assertEquals(0, harness.scenarioDamage.size(), "damage watches");
        assertFalse(seats.isEmpty());
        for (CrewSeat seat : seats) {
            assertFalse(harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }
}
