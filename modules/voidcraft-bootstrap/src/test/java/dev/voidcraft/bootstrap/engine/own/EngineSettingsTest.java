package dev.voidcraft.bootstrap.engine.own;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.config.ServerBootChecks;
import dev.voidcraft.bootstrap.config.ServerConfig;
import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class EngineSettingsTest {

    @Test
    void missingSettingsNeedNoWriteAndServerConfigRemainsIndependent(@TempDir Path config) throws IOException {
        var file = config.resolve("voidcraft-engine.properties");
        assertEquals(new ShipLoadDistances(320, 400), EngineSettings.load(config).distances());
        assertFalse(Files.exists(file));
        var server = config.resolve("voidcraft-server.json");
        var json = "{\"schema\":1,\"devCommands\":true}";
        Files.writeString(server, json);
        Files.writeString(file, "# In metres\nshipLoadDistance=128.5\nshipUnloadDistance=199\n");
        assertEquals(new ShipLoadDistances(128.5, 199), EngineSettings.load(config).distances());
        var operator = ServerConfig.load(config, k -> null, ignored -> { });
        assertTrue(operator.devCommands());
        var settings = EngineSettings.load(config);
        var checks = ServerBootChecks.environment(settings::distances, 6L << 30, operator.definition(2),
                operator.devCommands(), true, true);
        assertTrue(checks.get(0).message().startsWith("Ship engine check shipLoadDistance=128.5"));
        assertEquals(json, Files.readString(server));
    }

    @Test
    void rejectAmbiguousOrImpossibleDistancesBeforeOpeningShips(@TempDir Path config) throws IOException {
        var file = config.resolve("voidcraft-engine.properties");
        for (String invalid : List.of("shipLoadDistance=0", "shipUnloadDistance=-1", "shipLoadDistance=NaN",
                "shipLoadDistance=401", "shipUnloadDistance=Infinity", "shipLoadDistance=big",
                "shipLoadDistance=10\nshipLoadDistance=20", "shipLoadDistnce=123")) {
            Files.writeString(file, invalid);
            var error = assertThrows(IllegalArgumentException.class, () -> EngineSettings.load(config), invalid);
            assertTrue(error.getMessage().contains(file.getFileName().toString()));
            assertEquals(invalid, Files.readString(file));
        }
    }
}
