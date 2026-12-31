package dev.voidcraft.bootstrap.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #999's operator settings: the far-hull range cap the issue asks for, and the budgets.
 *
 * <p>Red without {@link FarHullConfig}: there is no cap and no way to turn far hulls off; red without its clamps an
 * operator's typo could send 10 MB a tick or a range of a million kilometres.
 */
class FarHullConfigTest {

    @TempDir
    Path config;

    @Test
    void noFileIsTheDefaults() {
        FarHullConfig loaded = FarHullConfig.load(config);
        assertEquals(FarHullConfig.defaults(), loaded);
        assertTrue(loaded.enabled());
        assertEquals(48_000, loaded.maxRangeMetres());
    }

    @Test
    void theOperatorCapsTheRangeAndCanTurnThemOff() throws IOException {
        Files.writeString(config.resolve(FarHullConfig.FILE), "enabled=false\nmaxRangeMetres=12000\n",
                StandardCharsets.UTF_8);
        FarHullConfig loaded = FarHullConfig.load(config);
        assertFalse(loaded.enabled());
        assertEquals(12_000, loaded.maxRangeMetres());
        assertEquals(12_000, loaded.interest(128).cap());
        assertEquals(64, loaded.interest(128).innerRadius(), "inside half the engine's load distance: the engine's");
        assertTrue(loaded.problems().isEmpty());
    }

    @Test
    void wildValuesAreClampedAndBadOnesNamed() {
        Properties properties = new Properties();
        properties.setProperty("maxRangeMetres", "1e12");
        properties.setProperty("playerBytesPerTick", "99999999");
        properties.setProperty("totalBytesPerTick", "5");
        properties.setProperty("sizeFactor", "lots");
        properties.setProperty("enabled", "yes");
        FarHullConfig parsed = FarHullConfig.parse(properties);
        assertEquals(200_000, parsed.maxRangeMetres(), "never beyond the ceiling");
        assertEquals(65_536, parsed.playerBytesPerTick());
        assertEquals(65_536, parsed.totalBytesPerTick(), "the total is never below one player's share");
        assertEquals(200, parsed.sizeFactor(), "a word is not a number: the default");
        assertTrue(parsed.enabled(), "an unclear switch leaves them on");
        assertEquals(2, parsed.problems().size(), parsed.problems().toString());
    }
}
