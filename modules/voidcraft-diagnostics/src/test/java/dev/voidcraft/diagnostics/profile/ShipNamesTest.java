package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShipNamesTest {
    private static final List<String> SCENARIOS = List.of("sandbox", "fleet", "dogfight", "shield-stress",
            "damage-control", "galaxy-crossing", "galaxy-crossing-full", "halcyon-flight-2", "halcyon-flight");

    private static String read(String slug) {
        return ShipNames.readable(slug, SCENARIOS);
    }

    @Test
    void theLabelsVoidcraftsOwnBuildsWriteReadAsTheShipsName() {
        // ScenarioBuild.nameShip: "voidcraft-" + scope + "-" + ScenarioShip.keyOf(name), scope from ShipSpawnService,
        // MatchRuntime, HangarService and ScenarioManager ("scenario-" + run + "-" + definition id).
        assertEquals("Endeavour", read("voidcraft-spawn-3-endeavour"));
        assertEquals("USS Cosco", read("voidcraft-scenario-12-sandbox-uss-cosco"));
        assertEquals("Raider B", read("voidcraft-scenario-4-shield-stress-raider-b"));
        assertEquals("Target Drone", read("voidcraft-scenario-2-damage-control-target-drone"));
        assertEquals("Endeavour", read("voidcraft-scenario-7-galaxy-crossing-full-endeavour"),
                "the longest scenario id wins");
        assertEquals("Chaser 2", read("voidcraft-scenario-1-halcyon-flight-2-chaser-2"));
        assertEquals("Blue Endeavour", read("voidcraft-match-5-blue-endeavour"));
        assertEquals("Shuttle", read("voidcraft-hangar-1-shuttle"));
        assertEquals("Collision 88", read("voidcraft-collision-88"));
        // VesselLabel.of: "vessel-" + path + "-r" + revision + "-" + 8 hex.
        assertEquals("Patrol Corvette", read("vessel-patrol-corvette-r3-0a1b2c3d"));
        assertEquals("Ambush Endeavour", ShipNames.readable("voidcraft-scenario-9-ambush-endeavour", List.of()),
                "an unknown scenario keeps its id rather than guessing where it ends");
    }

    @Test
    void anyOtherLabelIsOnlyTidied() {
        assertEquals("Rustling Fern", read("rustling-fern"));
        assertEquals("My Ship", read("  my_ship "));
        assertEquals("ISS Dawn 2", read("iss-dawn-2"));
        assertEquals("", read(""));
        assertEquals("", read(null));
        assertEquals("Spawn 3", read("voidcraft-spawn-3"), "a bare scope keeps its words");
        String longest = read("voidcraft-spawn-1-" + "a-very-long-name-".repeat(4));
        assertTrue(longest.getBytes(StandardCharsets.UTF_8).length <= 32, longest);
    }

    @Test
    void duplicatesGetTheirAliasAndStayWithinThirtyTwoBytes() {
        var names = new LinkedHashMap<Integer, String>();
        names.put(9, "Strake");
        names.put(2, "strake");
        names.put(4, "Endeavour");
        names.put(5, "");
        names.put(6, "");
        names.put(1234567, "An Extraordinarily Long Shipname");
        names.put(7, "An Extraordinarily Long Shipname");
        Map<Integer, String> out = ShipNames.distinct(names);
        assertEquals("Strake 9", out.get(9));
        assertEquals("strake 2", out.get(2));
        assertEquals("Endeavour", out.get(4));
        assertEquals("", out.get(5), "no name stays no name: the client shows Ship 5");
        assertEquals("An Extraordinarily Long 1234567", out.get(1234567));
        assertEquals("An Extraordinarily Long Shipna 7", out.get(7));
        out.values().forEach(n -> assertTrue(n.getBytes(StandardCharsets.UTF_8).length <= 32, n));
    }
}
