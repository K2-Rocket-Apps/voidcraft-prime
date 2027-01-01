package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** An engine's light ends at the hull (owner, 2027-01-01: the lift engines glowed through the deck into the cabin). */
class HullShadeTest {

    /** A cabin 9 by 9 and 4 high, its deck at y = 0, with a lift engine's mouth below it at y = -1. */
    private static final HullShade.Solid CABIN = (x, y, z) -> x >= -5 && x <= 5 && z >= -5 && z <= 5 && y >= 0 && y <= 5
            && (x == -5 || x == 5 || z == -5 || z == 5 || y == 0 || y == 5);
    private static final Vector3d MOUTH = new Vector3d(0.5, -1.5, 0.5);

    @Test
    @DisplayName("the cabin's floor, walls and ceiling stay dark, the hull's underside and the ground are lit")
    void staysOutside() {
        HullShade.Picture light = HullShade.traced(MOUTH, 15.0, CABIN);
        for (double x = -3.5; x <= 4.5; x++) {
            for (double z = -3.5; z <= 4.5; z++) {
                assertFalse(HullShade.reaches(light, new Vector3d(x, 1.12, z)), "floor at " + x + " " + z);
                assertFalse(HullShade.reaches(light, new Vector3d(x, 4.9, z)), "ceiling at " + x + " " + z);
                assertTrue(HullShade.reaches(light, new Vector3d(x, -0.05, z)), "underside at " + x + " " + z);
                assertTrue(HullShade.reaches(light, new Vector3d(x, -6.0, z)), "ground at " + x + " " + z);
            }
        }
        for (double y = 1.5; y < 5.0; y++) {
            assertFalse(HullShade.reaches(light, new Vector3d(-3.95, y, 0.5)), "wall at " + y);
        }
    }

    @Test
    @DisplayName("through a hole in the deck it falls in, and only there")
    void throughAHole() {
        HullShade.Picture light = HullShade.traced(MOUTH, 15.0,
                (x, y, z) -> CABIN.at(x, y, z) && !(x == 0 && y == 0 && z == 0));
        assertTrue(HullShade.reaches(light, new Vector3d(0.5, 4.9, 0.5)), "the ceiling over the hole");
        assertFalse(HullShade.reaches(light, new Vector3d(3.5, 1.12, 3.5)), "the floor beside it");
    }

    @Test
    @DisplayName("each place in a picture stands for the direction that leads back to it")
    void folds() {
        for (int row = 0; row < HullShade.SIDE; row++) {
            for (int column = 0; column < HullShade.SIDE; column++) {
                Vector3d way = HullShade.direction(column, row, new Vector3d());
                assertEquals(1.0, way.length(), 1.0e-9);
                assertEquals(row * HullShade.SIDE + column, HullShade.place(way), column + ", " + row);
            }
        }
    }

    @Test
    @DisplayName("the distance is to the block's near face, whichever way it is looked")
    void measures() {
        HullShade.Solid wall = (x, y, z) -> x == 4 || y == -3;
        assertEquals(3.5, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(1, 0, 0), 20), 1.0e-9);
        assertEquals(2.5, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(0, -1, 0), 20), 1.0e-9);
        assertEquals(HullShade.OPEN, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(-1, 0, 0), 20));
        assertEquals(HullShade.OPEN, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(1, 0, 0), 3));
    }

    @Test
    @DisplayName("the shader reads the pictures in the size and order they are laid down")
    void shaderAgrees() throws IOException {
        try (var stream = HullShadeTest.class
                .getResourceAsStream("/assets/voidcraft/shaders/core/engine_light.fsh")) {
            String source = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(source.contains("const float SIDE = " + HullShade.SIDE + ".0;"));
            assertTrue(source.contains("const float ACROSS = " + HullShade.ACROSS + ".0;"));
        }
    }
}
