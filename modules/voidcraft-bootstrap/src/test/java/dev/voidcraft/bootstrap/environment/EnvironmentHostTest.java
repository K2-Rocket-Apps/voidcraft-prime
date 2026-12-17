package dev.voidcraft.bootstrap.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.environment.FileEnvironmentStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvironmentHostTest {

    @TempDir
    Path root;

    @Test
    @DisplayName("a saved ship comes back hot, and a bad config leaves the engine off")
    void restoresAndRefuses() throws Exception {
        Path world = root.resolve("world");
        Path config = root.resolve("config");
        Files.createDirectories(config);
        ShipKey ship = new ShipKey(19);
        FileEnvironmentStore seeded = new FileEnvironmentStore(world.resolve("voidcraft").resolve("environment"));
        seeded.save(ship, ShipThermalState.atCelsius(80.0, 40.0), new CrewDoseState(25L));

        EnvironmentHost host = EnvironmentHost.open(world, config, null);
        String line = host.report(ship);
        assertTrue(line.contains("hull=80.0C"), line);
        assertTrue(line.contains("dose=25nGy"), line);
        assertFalse(host.runtime().book().reading(ship).isPresent());

        Files.writeString(config.resolve(EnvironmentTuning.FILE_NAME), "version=9\n");
        EnvironmentHost refused = EnvironmentHost.open(world, config, null);
        assertEquals(0, refused.runtime().book().snapshot().size());

        EnvironmentHost killed = EnvironmentHost.open(world, root.resolve("empty-config"), "off");
        killed.save();
        assertTrue(killed.report(new ShipKey(3)).contains("hull=20.0C"));
        assertEquals(Optional.empty(), killed.runtime().book().reading(new ShipKey(3)));
    }

    @Test
    @DisplayName("sampling stores the exposure the inspect line prints")
    void sampleIsWhatInspectPrints() {
        EnvironmentHost host = EnvironmentHost.open(root.resolve("world"), root.resolve("config"), null);
        ShipKey ship = new ShipKey(4);
        var exposure = new StellarExposure(1.0, 1_000, Optional.empty(), 0.0);
        host.runtime().book().sample(
                ship, 20L, exposure, EnvironmentProtection.NONE, EnvironmentTuning.defaults());
        String line = host.report(ship);
        assertTrue(line.contains("solar=1.000"), line);
        assertTrue(line.contains("band=WARM") || line.contains("band=NOMINAL"), line);
    }
}
