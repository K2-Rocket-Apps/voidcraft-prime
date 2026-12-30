package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/** Ships between the Warp camera and the star were black: the Movie's light on them, and only there. */
class WarpSunlightTest {

    private static final Path SHADERS = Path.of("modules", "voidcraft-adapter-fabric-client", "src", "main",
            "resources", "assets", "voidcraft", "shaders", "core");

    @Test
    void flightAndTheBridgeKeepTheStarsLightAlone() {
        assertEquals(new Vector4f(), WarpSunlight.film(false, new Matrix4f().rotateY(1f)));
    }

    @Test
    void theKeyStaysAboveTheWorldHoweverTheCameraTurns() {
        Vector4f level = WarpSunlight.film(true, new Matrix4f());
        assertEquals(1f, level.w);
        assertTrue(level.y > 0.8f * (float) Math.sqrt(level.x * level.x + level.z * level.z), "from above");
        Vector4f rolled = WarpSunlight.film(true, new Matrix4f().rotateZ((float) Math.PI));
        assertEquals(-level.y, rolled.y, 1e-5f, "a camera on its head sees it below");
        assertEquals(1f, rolled.x * rolled.x + rolled.y * rolled.y + rolled.z * rolled.z, 1e-5f);
    }

    @Test
    void theShaderTakesItAndTheProgramDeclaresIt() throws IOException {
        assertTrue(Files.readString(SHADERS.resolve("space_sunlight.fsh")).contains("uniform vec4 Film;"));
        assertTrue(Files.readString(SHADERS.resolve("space_sunlight.json")).contains("\"Film\""));
    }
}
