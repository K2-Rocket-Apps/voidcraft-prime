package dev.voidcraft.client.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0148 D11: the skin is the outside of the hull only, and its distances run along the surface. */
class HullSkinTest {

    /** A hollow 6-block cube at the origin, walls one block thick, with a room inside. */
    private static HullSkin.Snapshot hollowCube(boolean holed) {
        int size = 6;
        boolean[] solid = new boolean[size * size * size];
        int[] colour = new int[solid.length];
        for (int z = 0; z < size; z++) {
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    boolean wall = x == 0 || y == 0 || z == 0 || x == size - 1 || y == size - 1 || z == size - 1;
                    int index = x + size * (y + size * z);
                    solid[index] = wall;
                    colour[index] = 0x808080 + x;
                }
            }
        }
        if (holed) {
            solid[0 + size * (2 + size * 2)] = false;
        }
        return new HullSkin.Snapshot(100, 64, -40, size, size, size, solid, colour);
    }

    @Test
    @DisplayName("a closed hull's skin is its outer faces only: none of its room's walls")
    void outsideOnly() {
        HullSkin skin = HullSkin.build(hollowCube(false), List.of());
        assertEquals(6 * 36, skin.size());
        for (int face = 0; face < skin.size(); face++) {
            int[] d = HullSkin.DIRECTIONS[skin.direction(face)];
            int nx = skin.x(face) + d[0] - 100;
            int ny = skin.y(face) + d[1] - 64;
            int nz = skin.z(face) + d[2] + 40;
            boolean outward = nx < 0 || ny < 0 || nz < 0 || nx > 5 || ny > 5 || nz > 5;
            assertTrue(outward, "face " + face + " looks into the room");
        }
        assertFalse(skin.cut());
    }

    @Test
    @DisplayName("a hole lets the outside in: the room's walls become skin too")
    void aHoleOpensTheRoom() {
        HullSkin skin = HullSkin.build(hollowCube(true), List.of());
        assertTrue(skin.size() > 6 * 36, "the room's inner faces join the skin: " + skin.size());
    }

    @Test
    @DisplayName("a hole held shut by a breach field keeps the room out of the skin, and is not skin itself")
    void aSealedHoleKeepsTheRoomOut() {
        HullSkin.Snapshot holed = hollowCube(true);
        boolean[] sealed = new boolean[holed.solid().length];
        sealed[0 + 6 * (2 + 6 * 2)] = true;
        HullSkin skin = HullSkin.build(new HullSkin.Snapshot(holed.minX(), holed.minY(), holed.minZ(), holed.sizeX(),
                holed.sizeY(), holed.sizeZ(), holed.solid(), holed.colour(), sealed), List.of());
        // The closed cube's 216 faces less the one the field stands in.
        assertEquals(6 * 36 - 1, skin.size());
        for (int face = 0; face < skin.size(); face++) {
            int[] d = HullSkin.DIRECTIONS[skin.direction(face)];
            int nx = skin.x(face) + d[0] - 100;
            int ny = skin.y(face) + d[1] - 64;
            int nz = skin.z(face) + d[2] + 40;
            assertTrue(nx < 0 || ny < 0 || nz < 0 || nx > 5 || ny > 5 || nz > 5, "face " + face + " looks inward");
        }
    }

    @Test
    @DisplayName("distance from an emitter grows along the surface and wraps round the corner")
    void surfaceDistance() {
        // An emitter in the room under the middle of the top face.
        HullSkin skin = HullSkin.build(hollowCube(false), List.<int[]>of(new int[] {102, 68, -38}));
        float nearest = Float.MAX_VALUE;
        float top = 0;
        float bottom = 0;
        for (int face = 0; face < skin.size(); face++) {
            float d = skin.distance(0, face);
            assertTrue(d < HullSkin.UNREACHED, "every face is reached");
            nearest = Math.min(nearest, d);
            if (skin.direction(face) == 2) {
                top = Math.max(top, d);
            }
            if (skin.direction(face) == 3) {
                bottom = Math.max(bottom, d);
            }
        }
        assertTrue(nearest < 1.5f, "the cell beside the emitter is nearly at zero: " + nearest);
        assertTrue(bottom > top, "the bottom is further round the hull than any of the top: " + bottom + " " + top);
        assertTrue(bottom >= 5.0f, "and further than straight through her: " + bottom);
    }
}
