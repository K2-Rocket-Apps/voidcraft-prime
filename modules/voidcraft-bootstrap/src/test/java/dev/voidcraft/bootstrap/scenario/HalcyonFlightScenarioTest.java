package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.PilotControlStyle;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HalcyonFlightScenarioTest {
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void sixIndependentChairsShareTheProductionFitAndCleanUpTogether(int set) {
        HalcyonFlightScenario definition = new HalcyonFlightScenario(set);
        String id = definition.id();
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(definition),
                harness.systems, stage);
        harness.step(null);
        manager.start(id, new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 63, 0.5), 0f, Optional.empty()));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        assertEquals(6, run.context().ships().size());
        assertEquals(6, stage.pilotStyles.size());
        int componentCount = -1;
        for (PilotControlStyle style : definition.styles()) {
            ScenarioShip ship = run.context().ship(HalcyonFlightScenario.shipName(style));
            var origin = ship.hullOrigin();
            assertEquals(style, stage.pilotStyles.get(origin.offset(0, 2, 7)));
            assertEquals(1, harness.systems.stations().stationsOf(ship.key(), StationRoles.CONN).size());
            int count = harness.systems.registry().recordsOf(ship.key()).size();
            if (componentCount < 0) {
                componentCount = count;
            }
            assertEquals(componentCount, count, "identical discovered fit on " + style);
            assertEquals(4, new ScenarioReadouts(harness.systems).reactors(ship.key()).size());
        }
        assertFalse(new HalcyonFlightScenario().guardsArena(), "players can use every ship");
        assertTrue(stage.announcements().stream().anyMatch(s -> s.contains(definition.styles().get(5).label())));
        var player = java.util.UUID.randomUUID();
        ScenarioControl control = new ScenarioControl(manager);
        control.board(id, player, 2);
        var firstDeck = stage.boardedAt(player).orElseThrow();
        control.board(id, player, 6);
        assertFalse(firstDeck.equals(stage.boardedAt(player).orElseThrow()), "visit another actual ship");
        org.junit.jupiter.api.Assertions.assertThrows(dev.voidcraft.bootstrap.devcommand.DevCommandException.class,
                () -> control.board("solo", player, 1));
        org.junit.jupiter.api.Assertions.assertThrows(dev.voidcraft.bootstrap.devcommand.DevCommandException.class,
                () -> control.board(id, player, 7));
        manager.stop();
        assertEquals(new WorldPoint(0.5, 63, 0.5), stage.returnedTo(player).orElseThrow(),
                "stop returns the player to before the first board, not into a removed hull");
        assertEquals(6, stage.deleted, "every assembled comparison hull is retired");
        assertTrue(manager.active().isEmpty());
    }
}
