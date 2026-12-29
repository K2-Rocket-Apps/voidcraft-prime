package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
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

        // The Cosco is the sandbox's default (SandboxCoscoIntegrationTest builds her end to end), her sister the
        // Tempest next (Issue #337); the fleet defaults to the Endeavour, built in seconds, and offers both
        // capital hulls (FleetCoscoIntegrationTest). The Resolution's five refits come last (PR #1065).
        assertEquals(List.of(CommandShips.COSCO, CommandShips.TEMPEST, CommandShips.ENDEAVOUR, CommandShips.ENDEAVOUR_2,
                CommandShips.ENDEAVOUR_3, CommandShips.ENDEAVOUR_4, CommandShips.ENDEAVOUR_5, CommandShips.STRAKE,
                CommandShips.BASTION, CommandShips.HORIZON, CommandShips.THESSALY, CommandShips.CONCORDANCE,
                CommandShips.AETERNUM, ResolutionRefit.ONE.option, ResolutionRefit.TWO.option,
                ResolutionRefit.THREE.option, ResolutionRefit.FOUR.option, ResolutionRefit.FIVE.option),
                manager.ships("sandbox"));
        assertEquals(List.of(CommandShips.ENDEAVOUR, CommandShips.STRAKE, CommandShips.COSCO, CommandShips.TEMPEST),
                manager.ships("fleet"));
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
        assertTrue(unknown.getMessage().contains("choose cosco or tempest or endeavour"), unknown.getMessage());
        ScenarioException none = assertThrows(ScenarioException.class,
                () -> manager.start("dogfight", request(Optional.of("endeavour"))));
        assertTrue(none.getMessage().contains("no ship to choose"), none.getMessage());
        assertTrue(manager.active().isEmpty(), "a refused start leaves nothing running");

        manager.start("sandbox", request(Optional.of("endeavour")));
        assertEquals(Optional.of("endeavour"), manager.active().orElseThrow().context().request().ship());
        manager.stop();
    }

    @Test
    void everyCapitalHullIsOfferedByBothCommandShipScenariosUnderItsOwnId() {
        ScenarioManager manager = manager(new ScenarioHarness());
        for (HullProfile profile : HullProfile.values()) {
            for (String scenario : List.of("sandbox", "fleet")) {
                ShipOption offered = manager.ships(scenario).stream().filter(option -> option.id().equals(profile.id()))
                        .findFirst().orElseThrow(() -> new AssertionError(scenario + " offers no " + profile.id()));
                assertEquals(profile.shipKey(), offered.name(), "the picker names her as the scenario does");
            }
        }
    }

    @Test
    void aNamedCapitalHullIsBuiltToItsOwnPlanAndArenaAndTheEndeavourToNone() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = manager(harness);
        harness.step(null);

        for (HullProfile profile : HullProfile.values()) {
            manager.start("sandbox", request(Optional.of(profile.id())));
            ScenarioRun sandbox = manager.active().orElseThrow();
            assertEquals(Optional.of(profile), SandboxScenario.capital(sandbox));
            assertEquals(CoscoSandbox.arena(profile), new SandboxScenario().arena(sandbox));
            manager.stop();

            manager.start("fleet", request(Optional.of(profile.id())));
            ScenarioRun fleet = manager.active().orElseThrow();
            assertEquals(Optional.of(profile), SandboxScenario.capital(fleet));
            assertEquals(CoscoSandbox.fleetArena(profile, FleetScenario.TORPEDO_STANDOFF),
                    new FleetScenario().arena(fleet));
            manager.stop();
        }
        manager.start("sandbox", request(Optional.of("endeavour")));
        assertEquals(Optional.empty(), SandboxScenario.capital(manager.active().orElseThrow()));
        manager.stop();
    }

    @Test
    void theTempestIsASmallerArenaThanTheCosco() {
        ArenaPlan cosco = CoscoSandbox.arena(HullProfile.COSCO);
        ArenaPlan tempest = CoscoSandbox.arena(HullProfile.TEMPEST);
        assertTrue(tempest.maxDz() - tempest.minDz() < cosco.maxDz() - cosco.minDz(), tempest + " vs " + cosco);
        assertTrue(tempest.maxDx() - tempest.minDx() < cosco.maxDx() - cosco.minDx(), tempest + " vs " + cosco);
    }

    @Test
    void aShipIdIsOneLowerCaseWord() {
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("USS Cosco", "USS Cosco", "flagship"));
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("", "x", "y"));
    }

    @Test
    void aShipIsDeclaredWithinWhatThePickerCanCarry() {
        // The picker's opening data carries 32/64/256 characters; a ship over them must fail where it
        // is declared, not inside openMenu as an "unexpected error" (ADR-0074).
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("a".repeat(33), "Name", ""));
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("cosco", "N".repeat(65), ""));
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("cosco", " ", ""));
        assertThrows(IllegalArgumentException.class, () -> new ShipOption("cosco", "USS Cosco", "d".repeat(257)));
        assertEquals("cosco", new ShipOption("cosco", "N".repeat(64), "d".repeat(256)).id());
    }
}
