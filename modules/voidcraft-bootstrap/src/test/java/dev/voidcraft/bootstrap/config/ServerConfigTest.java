package dev.voidcraft.bootstrap.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ServerConfigTest {

    @TempDir
    Path directory;

    @Test
    void fileWinsPerKeyAndLogsOverridesWithoutChangingTheJvm() throws IOException {
        write("""
                {"schema":1,"devCommands":false,"match":{"shipsPerSide":2,"timeLimitSeconds":45},
                 "protection":{"unclaimed":"protected","claims":[]},
                 "lobby":{"dimension":"minecraft:overworld","x":20,"y":70,"z":-20}}
                """);
        Map<String, String> legacy = Map.of("voidcraft.devCommands", "true", "voidcraft.damage.unclaimed", "open",
                "voidcraft.match.historyCount", "0xC");
        List<String> messages = new ArrayList<>();
        ServerConfig config = ServerConfig.load(directory, legacy::get, messages::add);
        assertFalse(config.devCommands());
        assertEquals(2, config.match().shipsPerSide());
        assertEquals(900, config.definition(2).timeLimitTicks());
        assertEquals(12, config.match().historyCount());
        assertEquals(20, config.lobby().orElseThrow().cell().x());
        assertTrue(config.claims().orElseThrow().isEmpty());
        assertTrue(messages.stream().anyMatch(line -> line.contains("devCommands") && line.contains("-D")));
        assertTrue(messages.stream().anyMatch(line -> line.contains("protection.unclaimed") && line.contains("-D")));
    }

    @Test
    void rejectsInvalidKeysWithAllowedValues() throws IOException {
        for (String[] invalid : List.of(
                new String[]{"{\"schema\":2}", "schema", "1"},
                new String[]{"{\"schema\":1,\"match\":{\"timeLimitSeconds\":5}}", "match.timeLimitSeconds", "10..3600"},
                new String[]{"{\"schema\":1,\"match\":{\"timeLimitSeconds\":1.5}}",
                        "match.timeLimitSeconds", "10..3600"},
                new String[]{"{\"schema\":1,\"arena\":{\"halfX\":12}}", "arena.halfX", "48..768"},
                new String[]{"{\"schema\":1,\"queue\":{\"minPlayers\":5,\"maxPlayers\":4}}",
                        "queue.minPlayers", "1..4"},
                new String[]{"{\"schema\":1,\"protection\":{\"unclaimed\":\"allow\"}}",
                        "protection.unclaimed", "open, protected"},
                new String[]{"{\"schema\":1,\"lobby\":{\"dimension\":\"Bad\",\"x\":0,\"y\":70,\"z\":0}}",
                        "lobby.dimension", "namespace:path"},
                new String[]{"{\"schema\":1,\"devCommands\":\"true\"}", "devCommands", "true or false"},
                new String[]{"{\"schema\":1,\"admin\":{\"permissionLevel\":2}}", "admin.permissionLevel", "3..4"})) {
            write(invalid[0]);
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> ServerConfig.load(directory, key -> null, message -> { }));
            assertTrue(error.getMessage().contains(invalid[1]), error.getMessage());
            assertTrue(error.getMessage().contains(invalid[2]), error.getMessage());
        }
    }

    @Test
    void legacySettingsStillWorkWithoutAConfigFile() {
        Map<String, String> legacy = Map.of("voidcraft.devCommands", "true", "voidcraft.vs.worldResidency", "false",
                "voidcraft.match.arena", "voidcraft:space,20000.5,128,30000.5",
                "voidcraft.scenario.buildMutationsPerTick", "1024", "voidcraft.match.permissionLevel", "4");
        ServerConfig config = ServerConfig.load(directory, legacy::get, ignored -> { });
        assertTrue(config.devCommands());
        assertFalse(config.worldResidency());
        assertEquals(20_000.5, config.arena().centre().x());
        assertEquals(1024, config.buildTuning().mutationsPerTick());
        assertEquals(4, config.adminLevel());
    }

    @Test
    void aStreamedBuildTakesAtMostFifteenMillisecondsOfATickUnlessToldOtherwise() throws IOException {
        assertEquals(15_000_000L, ServerConfig.load(directory, key -> null, ignored -> { }).buildTuning()
                .nanosPerTick());
        Map<String, String> legacy = Map.of("voidcraft.scenario.buildMillisPerTick", "0");
        assertEquals(0L, ServerConfig.load(directory, legacy::get, ignored -> { }).buildTuning().nanosPerTick());
        write("{\"schema\":1,\"scenario\":{\"buildMillisPerTick\":40}}");
        assertEquals(40_000_000L, ServerConfig.load(directory, key -> null, ignored -> { }).buildTuning()
                .nanosPerTick());
    }

    @Test
    void retainsLegacyLevelFourPermissionAndOnlyTheFileCanOverrideIt() throws IOException {
        String property = "voidcraft.match.permissionLevel";
        for (String value : List.of("0x4", "5")) {
            Map<String, String> legacy = Map.of(property, value);
            assertEquals(4, ServerConfig.load(directory, legacy::get, ignored -> { }).adminLevel());
        }
        write("{\"schema\":1,\"admin\":{\"permissionLevel\":3}}");
        List<String> messages = new ArrayList<>();
        assertEquals(3, ServerConfig.load(directory, Map.of(property, "0x4")::get, messages::add).adminLevel());
        assertTrue(messages.stream().anyMatch(line -> line.contains("admin.permissionLevel overrides -D" + property)));
    }

    private void write(String json) throws IOException {
        Files.writeString(directory.resolve(ServerConfig.FILE), json);
    }
}
