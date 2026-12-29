package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.warp.Warp.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The operator's speeds for the ways of going to warp. */
class WarpConfigTest {

    @Test
    void transwarpIsFasterButNeverTooShortToSee() {
        WarpConfig config = WarpConfig.defaults();
        assertEquals(620, config.transitTicks(620, Kind.NORMAL));
        assertEquals(207, config.transitTicks(620, Kind.TRANSWARP));
        assertEquals(620, config.transitTicks(620, Kind.RIPTIDE));
        assertEquals(120, config.transitTicks(130, Kind.TRANSWARP), "her going and her coming never overlap");
        assertEquals(40, config.transitTicks(40, Kind.NORMAL), "an ordinary warp is as it was");
    }

    @Test
    void theFileSetsThem(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve(WarpConfig.FILE), "transwarp_speed=2\nriptide_speed=900\n");
        WarpConfig config = WarpConfig.load(directory);
        assertEquals(2.0, config.transwarpSpeed());
        assertEquals(1.0, config.riptideSpeed(), "out of range keeps the default");
    }
}
