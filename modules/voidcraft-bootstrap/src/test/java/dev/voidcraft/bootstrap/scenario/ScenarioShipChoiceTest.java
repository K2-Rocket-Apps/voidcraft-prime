package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0074's server half: which ships a scenario offers to command, how a named one is checked, and
 * that a start with none named is given the default.
 */
class ScenarioShipChoiceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a074");

    private static ScenarioManager manager(ScenarioHarness harness) {
        return new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario())
                .register(new FleetScenario()).register(new DogfightScenario()), harness.systems,
                new FakeScenarioStage(harness.world));
    }

    private static ScenarioStartRequest request(Optional<String> ship) {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), ship);
    }

    @Test
    void theCommandShipScenariosOfferTheirShipsAndTheFightsOfferNone() {
        ScenarioManager manager = manager(new ScenarioHarness());

        // The Cosco is the sandbox's default (SandboxCoscoIntegrationTest builds her end to end); the fleet
        // still fights from the Endeavour alone.
        assertEquals(List.of(CommandShips.COSCO, CommandShips.ENDEAVOUR), manager.ships("sandbox"));
        assertEquals(List.of(CommandShips.ENDEAVOUR), manager.ships("fleet"));
        assertEquals(List.of(), manager.ships("dogfight"));
        assertThrows(ScenarioException.class, () -> manager.ships("nowhere"));
    }

    @Test
    void aStartWithNoShipNamedIsGivenTheDefaultAndSaysSo() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = manager(harness);
        harness.step(null);

        // Started and stopped before its first tick: nothing is planned or built.
        List<String> lines = manager.start("sandbox", request(Optional.empty()));

        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Your ship: USS Cosco")), lines.toString());
        assertEquals(Optional.of("cosco"), manager.active().orElseThrow().context().request().ship());
        manager.stop();

        lines = manager.start("fleet", request(Optional.empty()));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Your ship: Endeavour")), lines.toString());
        manager.stop();
    }

    @Test
    void aNamedShipIsCheckedAgainstWhatTheScenarioOffers() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = manager(harness);
        harness.step(null);

        ScenarioException unknown = assertThrows(ScenarioException.class,
                () -> manager.start("sandbox", request(Optional.of("enterprise"))));
        assertTrue(unknown.getMessage().contains("choose cosco or endeavour"), unknown.getMessage());
        ScenarioException none = assertThrows(ScenarioException.class,
                () -> manager.start("dogfight", request(Optional.of("endeavour"))));
        assertTrue(none.getMessage().contains("no ship to choose"), none.getMessage());
        assertTrue(manager.active().isEmpty(), "a refused start leaves nothing running");

        manager.start("sandbox", request(Optional.of("endeavour")));
        assertEquals(Optional.of("endeavour"), manager.active().orElseThrow().context().request().ship());
        manager.stop();
    }

    @Test
    void aShipIdIsOneLowerCaseWord() {
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("USS Cosco", "USS Cosco", "flagship"));
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("", "x", "y"));
    }
}
