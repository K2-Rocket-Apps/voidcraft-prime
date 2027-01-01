package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.planet.PlanetWorldAccess;
import dev.voidcraft.persistence.planet.EngineWorld;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EngineStartupTest {

    @Test
    void bothEntrypointsChooseTheSameWorldWithoutWritingDuringSelection(@TempDir Path saves) throws Exception {
        var own = new PlanetWorldAccess();
        var old = new PlanetWorldAccess();
        PlanetPreLaunch.install(own, true);
        PlanetPreLaunch.install(old, false);
        Path world = saves.resolve("flight");
        assertTrue(own.refusal(world).isEmpty());
        assertTrue(old.refusal(world).isEmpty());
        assertFalse(Files.exists(world));
        EngineWorld.openOwn(world);
        Path marker = world.resolve("voidcraft/engine.properties");
        byte[] original = Files.readAllBytes(marker);
        assertTrue(own.refusal(world).isEmpty());
        assertTrue(old.refusal(world).orElseThrow().contains("different ship engine"));
        assertArrayEquals(original, Files.readAllBytes(marker));
        assertFalse(Files.exists(world.resolve("session.lock")));
    }

    @Test
    void neitherBuildCanOpenAHalfConvertedCopy(@TempDir Path world) throws Exception {
        Path marker = world.resolve("voidcraft/engine.properties");
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "version=1\nengine=converting\n");
        for (boolean selected : new boolean[] {true, false}) {
            var bridge = new PlanetWorldAccess();
            PlanetPreLaunch.install(bridge, selected);
            assertTrue(bridge.refusal(world).orElseThrow().contains("unfinished"));
            assertTrue(bridge.refusal(world.resolveSibling("unrelated")).isEmpty());
            assertFalse(Files.exists(world.resolve("session.lock")));
        }
    }
}
