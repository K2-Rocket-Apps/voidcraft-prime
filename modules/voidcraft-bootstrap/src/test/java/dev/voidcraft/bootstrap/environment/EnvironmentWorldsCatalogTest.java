package dev.voidcraft.bootstrap.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvironmentWorldsCatalogTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");

    @TempDir
    Path directory;

    @Test
    @DisplayName("the jar ships Sol's flare, Earth's belt, the planets' air and shadows, re-entry and cooling")
    void jar() {
        EnvironmentWorlds worlds = EnvironmentWorldsCatalog.load(directory);
        assertTrue(worlds.flares().containsKey(SOL));
        assertTrue(worlds.planets().get(EARTH).belt().isPresent());
        assertTrue(worlds.planets().get(EARTH).atmospherePermille() > 0);
        assertTrue(worlds.planets().get(EARTH).occluderRadiusMetres() > 0);
        assertTrue(worlds.reentry().solarAtDouble() > 0.0);
        assertTrue(worlds.cooling().degreesPerUnit() > 0.0);
    }

    @Test
    @DisplayName("Earth's belt is clear of the approach and orbits ships sit in, and below Luna")
    void beltIsClearOfWhereShipsSit() {
        EnvironmentWorlds.Belt belt = EnvironmentWorldsCatalog.load(directory).planets().get(EARTH).belt()
                .orElseThrow();
        long metres = 100_000L;
        // charts.json: Earth's arrival radius is 200,000 m; Luna is 264,400 m out and 1,000 m across.
        assertTrue(belt.innerMetres() > 205_000L * metres, "inner " + belt.innerMetres());
        assertTrue(belt.outerMetres() < 262_000L * metres, "outer " + belt.outerMetres());
    }

    @Test
    @DisplayName("a re-entry threshold that would overflow the heat is refused")
    void silllyThresholdRefused() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new EnvironmentWorlds.Reentry(1.0e-300, 8.0));
    }

    @Test
    @DisplayName("an overlay replaces or removes entries; a broken overlay leaves the jar's")
    void overlay() throws Exception {
        Path file = directory.resolve(EnvironmentWorldsCatalog.OPERATOR_WORLDS);
        Files.writeString(file, """
                {"schema": 1,
                 "flares": [{"star": "voidcraft:sol", "enabled": false}],
                 "worlds": [{"body": "voidcraft:sol/earth", "occluder_radius_m": 1000}]}
                """);
        EnvironmentWorlds worlds = EnvironmentWorldsCatalog.load(directory);
        assertTrue(worlds.flares().isEmpty());
        assertEquals(1000L, worlds.planets().get(EARTH).occluderRadiusMetres());
        assertTrue(worlds.planets().get(EARTH).belt().isEmpty());

        Files.writeString(file, "{\"schema\": 1, \"nonsense\": 1}");
        assertTrue(EnvironmentWorldsCatalog.load(directory).flares().containsKey(SOL));
    }
}
