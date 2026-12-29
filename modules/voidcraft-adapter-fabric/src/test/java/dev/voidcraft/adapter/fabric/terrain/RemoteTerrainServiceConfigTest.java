package dev.voidcraft.adapter.fabric.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #1002: the operator's switches for serving distant ground.
 *
 * <p>Red without {@link RemoteTerrainService.Config}: the class does not exist without this change. Each test names the
 * rule it would catch being broken.
 */
class RemoteTerrainServiceConfigTest {

    @Test
    void noFileMeansOnWithUngeneratedColumnsHidden(@TempDir Path config) {
        var loaded = RemoteTerrainService.Config.load(config);
        // Red if a fresh server ran its generator for every client's horizon: that is the operator's choice to make.
        assertTrue(loaded.enabled());
        assertFalse(loaded.generateUnknown());
        assertEquals(256, loaded.maxRadiusChunks());
    }

    @Test
    void theGeneratorRunsOnlyWhenTheOperatorSaysSo() {
        Properties properties = new Properties();
        properties.setProperty("ungenerated", "generator");
        assertTrue(RemoteTerrainService.Config.parse(properties).generateUnknown());
        properties.setProperty("ungenerated", "yes please");
        // Red if anything but the one word turned it on.
        assertFalse(RemoteTerrainService.Config.parse(properties).generateUnknown());
    }

    @Test
    void limitsAreHeldInsideTheirCeilings() {
        Properties properties = new Properties();
        properties.setProperty("maxRadiusChunks", "100000");
        properties.setProperty("playerBytesPerTick", "1");
        properties.setProperty("totalBytesPerTick", "99999999");
        var parsed = RemoteTerrainService.Config.parse(properties);
        // Red without the ceilings: one typo would let one client ask a server for a 16,000 km horizon.
        assertEquals(1_024, parsed.maxRadiusChunks());
        assertEquals(4_096, parsed.playerBytesPerTick());
        assertEquals(1_048_576, parsed.totalBytesPerTick());
    }

    @Test
    void eachPlayersShareHasDefaultsAndCeilings() {
        var defaults = RemoteTerrainService.Config.defaults();
        // A quarter of the reads the service keeps in flight, so four players' pages are read at once.
        assertEquals(RemoteTerrainService.READS_IN_FLIGHT / 4, defaults.playerReadsInFlight());
        assertEquals(8, defaults.playerPagesPerSecond());
        Properties properties = new Properties();
        properties.setProperty("playerReadsInFlight", "100000");
        properties.setProperty("playerPagesPerSecond", "0");
        var parsed = RemoteTerrainService.Config.parse(properties);
        // Red without the ceiling: one player could again hold every read the server's chunk storage is given.
        assertEquals(RemoteTerrainService.READS_IN_FLIGHT / 2, parsed.playerReadsInFlight());
        assertEquals(1, parsed.playerPagesPerSecond());
        properties.setProperty("playerReadsInFlight", "1");
        properties.setProperty("playerPagesPerSecond", "1000");
        parsed = RemoteTerrainService.Config.parse(properties);
        assertEquals(8, parsed.playerReadsInFlight());
        assertEquals(64, parsed.playerPagesPerSecond());
    }

    @Test
    void aTypoFallsBackToTheDefaultForThatKeyOnly() {
        Properties properties = new Properties();
        properties.setProperty("maxRadiusChunks", "lots");
        properties.setProperty("enabled", "false");
        var parsed = RemoteTerrainService.Config.parse(properties);
        assertEquals(256, parsed.maxRadiusChunks());
        assertFalse(parsed.enabled(), "the other keys still apply");
    }

    @Test
    void anUnreadableFileMeansTheDefaults(@TempDir Path config) throws Exception {
        // Not UTF-8 escapes: Properties refuses a malformed \\u escape with IllegalArgumentException.
        Files.writeString(config.resolve(RemoteTerrainService.Config.FILE), "enabled=false\nbad=\\u12\n");
        assertTrue(RemoteTerrainService.Config.load(config).enabled());
    }
}
