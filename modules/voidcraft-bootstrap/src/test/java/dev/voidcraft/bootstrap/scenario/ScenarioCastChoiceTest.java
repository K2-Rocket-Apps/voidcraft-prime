package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0136's server half: which scenarios cast their ships in roles, how a named cast is checked against what each
 * role offers, and that every role left out is given the ship the scenario was written for.
 */
class ScenarioCastChoiceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a136");

    private static ScenarioManager manager(ScenarioHarness harness) {
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        HangarService hangars = new HangarService(harness.systems, stage, harness.world.locator(),
                harness.world.proximity(), () -> true, player -> true);
        return new ScenarioManager(ScenarioCatalog.builtIn(hangars), harness.systems, stage);
    }

    private static ScenarioStartRequest request(Optional<String> ship, Map<String, String> cast) {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), ship, cast);
    }

    private static List<String> ids(ScenarioRole role) {
        return role.options().stream().map(ShipOption::id).toList();
    }

    @Test
    void theTowTheCaptureAndTheDogfightCastTheirShipsTheWrittenOneFirst() {
        ScenarioManager manager = manager(new ScenarioHarness());

        List<ScenarioRole> tow = manager.roles("tow");
        assertEquals(List.of("tower", "towed", "runner", "shielded"), tow.stream().map(ScenarioRole::id).toList());
        assertEquals(List.of("tug", "endeavour"), ids(tow.get(0)));
        assertEquals(List.of("drone"), ids(tow.get(1)));
        assertEquals(List.of("corvette", "endeavour"), ids(tow.get(2)));
        assertEquals(List.of("bastion", "halcyon", "endeavour", "strake"), ids(tow.get(3)));

        List<ScenarioRole> capture = manager.roles("capture");
        assertEquals(List.of("capturer", "captured", "shielded"), capture.stream().map(ScenarioRole::id).toList());
        assertEquals(List.of("endeavour", "strake"), ids(capture.get(0)));
        assertEquals(List.of("corvette"), ids(capture.get(1)));

        List<ScenarioRole> dogfight = manager.roles("dogfight");
        assertEquals(List.of("resolute", "endeavour", "strake", "tempest"), ids(dogfight.get(0)));
        assertEquals(List.of("raider", "resolute", "endeavour", "strake"), ids(dogfight.get(1)));
    }

    @Test
    void everyOtherScenarioCastsNothingAndTheCastScenariosOfferNoCommandShip() {
        ScenarioManager manager = manager(new ScenarioHarness());
        for (String id : manager.names()) {
            boolean cast = List.of("tow", "capture", "dogfight").contains(id);
            assertEquals(cast, !manager.roles(id).isEmpty(), id);
            if (cast) {
                assertEquals(List.of(), manager.ships(id), id + " offers roles, not a ship to command");
            }
        }
        assertTrue(manager.roles("dogfight").stream().flatMap(role -> role.options().stream())
                .noneMatch(option -> option.id().equals("cosco")), "the Cosco is cast in nothing");
    }

    @Test
    void aStartNamingPartOfTheCastIsGivenTheRestAsWrittenAndSaysSo() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = manager(harness);
        harness.step(null);

        List<String> lines = manager.start("tow", request(Optional.empty(), Map.of("tower", "endeavour")));

        assertEquals(Map.of("tower", "endeavour", "towed", "drone", "runner", "corvette", "shielded", "bastion"),
                manager.active().orElseThrow().context().request().cast());
        assertTrue(lines.contains("Cast: tower Endeavour, towed Drone (default), runner Corvette (default),"
                + " shielded Bastion (default)"), lines.toString());
        assertTrue(manager.status().stream().anyMatch(line -> line.startsWith("Cast: tower Endeavour")));
        manager.stop();

        manager.start("dogfight", request(Optional.empty(), Map.of()));
        assertEquals(Map.of("fighter", "resolute", "opponent", "raider"),
                manager.active().orElseThrow().context().request().cast());
        manager.stop();
    }

    @Test
    void aNamedCastIsCheckedAgainstWhatEachRoleOffers() {
        ScenarioHarness harness = new ScenarioHarness();
        ScenarioManager manager = manager(harness);
        harness.step(null);

        ScenarioException role = assertThrows(ScenarioException.class,
                () -> manager.start("tow", request(Optional.empty(), Map.of("pilot", "tug"))));
        assertTrue(role.getMessage().contains("no role called pilot in tow; roles: tower, towed, runner, shielded"),
                role.getMessage());
        ScenarioException ship = assertThrows(ScenarioException.class,
                () -> manager.start("capture", request(Optional.empty(), Map.of("capturer", "cosco"))));
        assertTrue(ship.getMessage().contains("choose endeavour or strake"), ship.getMessage());
        ScenarioException none = assertThrows(ScenarioException.class,
                () -> manager.start("sandbox", request(Optional.empty(), Map.of("tower", "tug"))));
        assertTrue(none.getMessage().contains("sandbox has no cast to choose; name its ship with ship <id>"),
                none.getMessage());
        ScenarioException shipOnCast = assertThrows(ScenarioException.class,
                () -> manager.start("tow", request(Optional.of("tug"), Map.of())));
        assertTrue(shipOnCast.getMessage().contains("name its cast with cast <role>=<ship>"), shipOnCast.getMessage());
        assertTrue(manager.active().isEmpty(), "a refused start leaves nothing running");
    }

    @Test
    void aScenarioOffersAShipOrACastNeverBoth() {
        ScenarioDefinition both = new ScenarioDefinition() {
            @Override
            public String id() {
                return "both";
            }

            @Override
            public String title() {
                return "BOTH";
            }

            @Override
            public String summary() {
                return "offers both";
            }

            @Override
            public ArenaPlan arena() {
                return new ArenaPlan(-4, 4, -4, 4, 8);
            }

            @Override
            public List<ShipOption> ships() {
                return List.of(CommandShips.ENDEAVOUR);
            }

            @Override
            public List<ScenarioRole> roles() {
                return List.of(new ScenarioRole("tower", "Tower", List.of(CommandShips.ENDEAVOUR)));
            }

            @Override
            public List<ScenarioStep> script(ScenarioRun run) {
                return List.of();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> new ScenarioRegistry().register(both));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioRole("Tower", "Tower",
                List.of(CommandShips.ENDEAVOUR)));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioRole("tower", "Tower", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ScenarioRole("tower", "Tower",
                List.of(CommandShips.ENDEAVOUR, CommandShips.ENDEAVOUR)));
    }
}
