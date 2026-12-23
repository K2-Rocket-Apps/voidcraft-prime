package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Light from the bore comes in at windows, by the side they are on, and nowhere else. */
class WindowLightTest {

    private static final int BASE = 1_000_000;
    private int looked;

    /** A room 11 wide, 5 high and 17 long inside walls one thick, in open space; bow is +z. */
    private int room(int x, int y, int z, boolean front, boolean side) {
        int dx = Math.abs(x - BASE);
        int dy = Math.abs(y - 64);
        int dz = Math.abs(z);
        if (dx > 6 || dy > 3 || dz > 9) {
            return WindowLight.OPEN;
        }
        if (dx < 6 && dy < 3 && dz < 9) {
            return x == BASE + 3 && y == 62 && z == 6 ? WindowLight.PARTIAL : WindowLight.OPEN;
        }
        if (front && z == 9 && dx <= 4 && dy <= 1 || side && x == BASE - 6 && dz <= 3 && dy <= 1) {
            return WindowLight.OPEN;
        }
        return WindowLight.SOLID;
    }

    private WindowLight lit(boolean front, boolean side) {
        WindowLight light = new WindowLight();
        assertTrue(finish(light, front, side, BASE, 64, 0) <= 40, "ready within two seconds");
        return light;
    }

    private int finish(WindowLight light, boolean front, boolean side, int x, int y, int z) {
        for (int step = 1; step <= 200; step++) {
            looked = 0;
            boolean done = light.step((cx, cy, cz) -> {
                looked++;
                return room(cx, cy, cz, front, side);
            }, x, y, z);
            assertTrue(looked <= WindowLight.LOOKS, "a step looks at no more cells than it promises: " + looked);
            if (done) {
                return step;
            }
        }
        return 201;
    }

    @Test
    @DisplayName("a room with no window stays dark, and the space round her is all light")
    void shut() {
        WindowLight light = lit(false, false);
        for (int z = -8; z <= 8; z++) {
            assertEquals(0, light.ahead(BASE, 64, z), "z " + z);
            assertEquals(0, light.abeam(BASE, 64, z), "z " + z);
            assertFalse(light.outside(BASE, 64, z));
        }
        assertTrue(light.outside(BASE, 64, 12) && light.outside(BASE, 70, 0) && light.outside(BASE - 9, 64, 0));
        assertEquals(1, light.ahead(BASE, 70, 0), 1e-2);
        assertEquals(1, light.abeam(BASE, 70, 0), 1e-2);
    }

    @Test
    @DisplayName("a forward window lights the room from ahead: brightest at the glass, fading aft, less in the corners")
    void forward() {
        WindowLight light = lit(true, false);
        assertTrue(light.ahead(BASE, 64, 8) > .5, "at the glass: " + light.ahead(BASE, 64, 8));
        float before = 2;
        for (int z = 8; z >= -8; z -= 4) {
            float now = light.ahead(BASE, 64, z);
            assertTrue(now < before && now > 0, "z " + z + ": " + now + " after " + before);
            before = now;
        }
        assertTrue(light.ahead(BASE, 64, -8) < .3 * light.ahead(BASE, 64, 8), "the back of the room is dim");
        assertTrue(light.ahead(BASE + 5, 66, 8) < light.ahead(BASE, 64, 8), "beside the window is dimmer than at it");
        assertTrue(light.abeam(BASE, 64, 4) < light.ahead(BASE, 64, 4), "it is the light from ahead, not from abeam");
    }

    @Test
    @DisplayName("a lit viewscreen lights a shut room from ahead, as a window in its place would, and nothing outside")
    void viewscreen() {
        WindowLight light = new WindowLight();
        for (int i = 0; i < 60 && !light.step((x, y, z) -> z == 9 && Math.abs(x - BASE) <= 4 && Math.abs(y - 64) <= 1
                ? WindowLight.SCREEN : room(x, y, z, false, false), BASE, 64, 0); i++) {
            assertTrue(i < 59, "finished");
        }
        assertTrue(light.ahead(BASE, 64, 8) > .4, "at the screen: " + light.ahead(BASE, 64, 8));
        assertTrue(light.ahead(BASE, 64, 0) > .05, "it reaches aft");
        assertTrue(light.ahead(BASE, 64, 0) < light.ahead(BASE, 64, 8), "and fades");
        assertEquals(0, light.abeam(BASE, 64, 8), "it shows the light ahead and no other");
        assertFalse(light.outside(BASE, 64, 8), "a screen is no way out");
    }

    @Test
    @DisplayName("a side window lights the room from abeam, on its own side")
    void side() {
        WindowLight light = lit(false, true);
        assertTrue(light.abeam(BASE - 5, 64, 0) > .4, "at the glass: " + light.abeam(BASE - 5, 64, 0));
        assertTrue(light.abeam(BASE + 5, 64, 0) < .5 * light.abeam(BASE - 5, 64, 0), "the far side is dimmer");
        assertTrue(light.abeam(BASE - 5, 64, 0) > light.ahead(BASE - 5, 64, 0));
    }

    @Test
    @DisplayName("a desk in the room is lit like the air beside it, and lets nothing through a wall")
    void desk() {
        WindowLight light = lit(true, false);
        float desk = light.ahead(BASE + 3, 62, 6);
        assertTrue(desk > 0 && desk <= light.ahead(BASE + 3, 63, 6) + 1e-2, "the desk: " + desk);
        assertEquals(0, light.ahead(BASE + 6, 64, 0), "inside the wall");
    }

    @Test
    @DisplayName("the volume follows the viewer, and the old one stands until the new one is whole")
    void follows() {
        WindowLight light = lit(true, false);
        int corner = light.cornerZ();
        assertEquals(BASE - WindowLight.WIDE / 2, light.cornerX());
        assertFalse(light.step((x, y, z) -> room(x, y, z, true, false), BASE, 64, 20));
        assertTrue(light.ready());
        assertEquals(corner, light.cornerZ(), "not moved yet");
        assertTrue(finish(light, true, false, BASE, 64, 20) <= 40);
        assertEquals(20 - WindowLight.LONG / 2, light.cornerZ(), "moved, whole");
        assertTrue(light.ahead(BASE, 64, 8) > .5, "and the same cell still has its light");
        light.forget();
        assertFalse(light.ready());
        assertEquals(0, light.ahead(BASE, 64, 8));
    }

    @Test
    @DisplayName("a wall shot open lets the light in soon after")
    void changes() {
        WindowLight light = lit(false, false);
        assertEquals(0, light.ahead(BASE, 64, 8));
        for (int i = 0; i < 200 && light.ahead(BASE, 64, 8) == 0; i++) {
            light.step((x, y, z) -> room(x, y, z, true, false), BASE, 64, 0);
        }
        assertTrue(light.ahead(BASE, 64, 8) > .5);
    }

    @Test
    @DisplayName("a jump that moves her before the view leaves the room lit: a view millions of blocks off is not hers")
    void jump() {
        BlockRegion hull = BlockRegion.between(new BlockCell(BASE - 7, 61, -10), new BlockCell(BASE + 7, 67, 10));
        WindowLight.Cells cells = (x, y, z) -> room(x, y, z, true, false);
        WindowLight light = new WindowLight();
        for (int i = 0; i < 100; i++) {
            light.step(cells, hull, BASE + .5, 64.5, .5);
        }
        float before = light.ahead(BASE, 64, 8);
        assertTrue(before > .5, "lit before the jump: " + before);
        light.step(cells, hull, BASE - 5_599_400.5, 126.5, -5_559_950.5);
        for (int i = 0; i < 100; i++) {
            light.step(cells, hull, BASE + .5, 64.5, .5);
            assertEquals(before, light.ahead(BASE, 64, 8), "tick " + i + " after the jump");
        }
    }

    @Test
    @DisplayName("a view from well outside her still has its volume")
    void outsideHer() {
        BlockRegion hull = BlockRegion.between(new BlockCell(BASE - 7, 61, -10), new BlockCell(BASE + 7, 67, 10));
        WindowLight light = new WindowLight();
        for (int i = 0; i < 60; i++) {
            light.step((x, y, z) -> room(x, y, z, true, false), hull, BASE + 40, 80, -60);
        }
        assertTrue(light.ready());
        assertEquals(-60 - WindowLight.LONG / 2, light.cornerZ());
    }

    @Test
    @DisplayName("the picture for the graphics card holds the same numbers, floor beside floor")
    void atlas() {
        WindowLight light = lit(true, false);
        int[] atlas = light.atlas();
        assertEquals(WindowLight.ATLAS_WIDE * WindowLight.ATLAS_HIGH, atlas.length);
        int x = BASE - light.cornerX();
        int y = 64 - light.cornerY();
        int z = 8 - light.cornerZ();
        int at = atlas[(y / WindowLight.FLOORS_ACROSS * WindowLight.LONG + z) * WindowLight.ATLAS_WIDE
                + y % WindowLight.FLOORS_ACROSS * WindowLight.WIDE + x];
        // Kept as a square root, so that the dim end is not a staircase.
        float red = (at & 255) / 255f;
        assertEquals(light.ahead(BASE, 64, 8), red * red, .01);
        assertEquals(255, at >>> 24);
    }
}
