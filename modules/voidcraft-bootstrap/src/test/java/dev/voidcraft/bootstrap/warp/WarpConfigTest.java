package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The operator's warp switches. ADR-0185: how fast Transwarp and Riptide go is the drive's own table now, not two
 * operator speeds, so a file that still names them keeps loading and says they are ignored.
 */
class WarpConfigTest {

    @Test
    void oldSpeedKeysAreIgnoredAndSaid(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve(WarpConfig.FILE),
                "transwarp_speed=2\nriptide_speed=900\nseconds_per_light_year=12\n");
        WarpConfig config = WarpConfig.load(directory);
        assertEquals(12.0, config.secondsPerLightYear(), "the rest of the file is read");
        assertTrue(config.origin().contains("transwarp_speed and riptide_speed are ignored"), config.origin());
    }

    @Test
    void aFileWithoutThemSaysNothingAboutThem(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve(WarpConfig.FILE), "seconds_per_light_year=12\n");
        assertFalse(WarpConfig.load(directory).origin().contains("ignored"));
        assertEquals("defaults", WarpConfig.defaults().origin());
    }
}
