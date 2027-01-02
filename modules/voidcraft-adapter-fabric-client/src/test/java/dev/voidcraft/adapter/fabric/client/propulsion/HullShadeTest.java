package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** An engine's light ends at the hull (owner, 2027-01-01: the lift engines glowed through the deck into the cabin). */
class HullShadeTest {

    /** A cabin 9 by 9 and 4 high, its deck at y = 0, with a lift engine's mouth below it at y = -1. */
    private static final HullShade.Blocks CABIN = full((x, y, z) -> inCabin(x, y, z));

    /** Blocks that fill their cells. */
    private interface Cells {
        boolean at(int x, int y, int z);
    }

    private static HullShade.Blocks full(Cells cells) {
        return (x, y, z, from, way, entered) -> cells.at(x, y, z) ? entered : HullShade.OPEN;
    }

    private static boolean inCabin(int x, int y, int z) {
        return x >= -5 && x <= 5 && z >= -5 && z <= 5 && y >= 0 && y <= 5
            && (x == -5 || x == 5 || z == -5 || z == 5 || y == 0 || y == 5);
    }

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
                full((x, y, z) -> inCabin(x, y, z) && !(x == 0 && y == 0 && z == 0)));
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
        HullShade.Blocks wall = full((x, y, z) -> x == 4 || y == -3);
        assertEquals(3.5, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(1, 0, 0), 20), 1.0e-9);
        assertEquals(2.5, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(0, -1, 0), 20), 1.0e-9);
        assertEquals(HullShade.OPEN, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(-1, 0, 0), 20));
        assertEquals(HullShade.OPEN, HullShade.march(wall, new Vector3d(0.5, 0.5, 0.5), new Vector3d(1, 0, 0), 3));
    }

    private final Map<Integer, Integer> rows = new HashMap<>();
    private final HullShade shade = new HullShade((slot, row, far, offset) -> rows.merge(slot, 1, Integer::sum));

    private HullShade.Picture work(Vector3d from, double until) {
        HullShade.Picture each = null;
        for (double now = 0.0; now < until; now += 1.0 / 60.0) {
            each = shade.of(1, from, 15.0, now);
            shade.work(CABIN, now);
        }
        return each;
    }

    @Test
    @DisplayName("an engine gives no light until it is known where it falls, then all of it")
    void firstKnown() {
        HullShade.Picture each = shade.of(1, MOUTH, 15.0, 0.0);
        assertEquals(0.0f, each.shown(0.0));
        work(MOUTH, 5.0);
        assertEquals(1.0f, each.shown(5.0));
        assertTrue(rows.get(each.slot) >= HullShade.SIDE, "every row was laid down");
    }

    @Test
    @DisplayName("an engine keeps its picture while it burns; another engine or another ship has its own")
    void keepsItsPicture() {
        HullShade.Picture each = work(MOUTH, 1.0);
        assertSame(each, shade.of(1, new Vector3d(MOUTH).add(0.01, 0.01, 0.01), 15.0, 1.0), "numbers off the wire");
        assertNotSame(each, shade.of(1, new Vector3d(MOUTH).add(1, 0, 0), 15.0, 1.0));
        assertNotSame(each, shade.of(2, MOUTH, 15.0, 1.0));
    }

    @Test
    @DisplayName("with more engines than pictures the one not lit for longest gives way, and every slot is a real one")
    void givesWay() {
        HullShade.Picture first = shade.of(1, MOUTH, 15.0, 0.0);
        for (int i = 1; i < HullShade.MOST; i++) {
            shade.of(1, new Vector3d(MOUTH).add(i, 0, 0), 15.0, i);
        }
        HullShade.Picture late = shade.of(1, new Vector3d(MOUTH).add(0, 0, 50), 15.0, 99.0);
        assertSame(first, late);
        assertEquals(0.0f, late.shown(99.0), "what it held was another engine's");
        assertTrue(late.slot >= 0 && late.slot < HullShade.MOST);
    }

    @Test
    @DisplayName("what was known of the last world is forgotten in the next")
    void forgets() {
        HullShade.Picture each = work(MOUTH, 2.0);
        assertTrue(each.shown(2.0) > 0.9f);
        shade.forget();
        assertEquals(0.0f, shade.of(1, MOUTH, 15.0, 2.0).shown(2.0));
    }

    @Test
    @DisplayName("a picture goes on being kept fresh: a hole shot later lets light in")
    void freshens() {
        HullShade.Picture each = work(MOUTH, 2.0);
        Vector3d ceiling = new Vector3d(0.5, 4.9, 0.5);
        assertFalse(HullShade.reaches(each, ceiling));
        HullShade.Blocks holed = full((x, y, z) -> inCabin(x, y, z) && !(x == 0 && y == 0 && z == 0));
        for (int i = 0; i < 20_000 && !HullShade.reaches(each, ceiling); i++) {
            shade.of(1, MOUTH, 15.0, 2.0 + i);
            shade.work(holed, 2.0 + i);
        }
        assertTrue(HullShade.reaches(each, ceiling));
    }

    @Test
    @DisplayName("the shader's turn of a direction is the ship's own, from the numbers it is handed")
    void turnsAsTheShipDoes() {
        Quaternionf turn = new Quaternionf().rotateXYZ(0.4f, -1.1f, 2.0f);
        float[] q = HullShade.packed(turn, new Vector3d(1, 2, 3), 7);
        assertArrayEquals(new float[] {1, 2, 3, 7}, java.util.Arrays.copyOfRange(q, 4, 8));
        Vector3f v = new Vector3f(0.3f, -0.8f, 0.5f);
        Vector3f axis = new Vector3f(q[0], q[1], q[2]);
        // engine_light.fsh: v += 2 cross(turn.xyz, cross(turn.xyz, v) + turn.w v)
        Vector3f shader = new Vector3f(axis).cross(v).add(new Vector3f(v).mul(q[3]));
        shader = new Vector3f(axis).cross(shader).mul(2.0f).add(v);
        assertEquals(0.0f, shader.distance(turn.transform(new Vector3f(v))), 1.0e-5f);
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
