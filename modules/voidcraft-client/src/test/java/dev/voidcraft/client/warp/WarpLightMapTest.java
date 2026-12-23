package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which light her rooms are drawn by while the pass that lights them from the bore is on its way, and once it is. */
class WarpLightMapTest {

    private static final int GREY = 0xFF808080;
    private static final int LAMPS = 5;

    private final WarpLightMap map = new WarpLightMap();
    private final WarpConductor.Frame transit = transit();

    private static WarpConductor.Frame transit() {
        WarpConductor.Input in = new WarpConductor.Input();
        in.stage = WarpVisuals.Stage.TRANSIT;
        in.t = 12;
        in.clock = 69;
        in.charge = 1;
        in.progress = 12 / 34.;
        in.duration = 34;
        in.turbulence = -1;
        WarpConductor.Frame frame = new WarpConductor.Frame();
        WarpConductor.conduct(in, frame);
        frame.stage = in.stage;
        frame.shown = true;
        return frame;
    }

    /** The game writes the whole map; @return what a wall under a few lamps is drawn by then */
    private int written() {
        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                assertEquals(Integer.toHexString(map.texel(block, sky, GREY, transit)),
                        Integer.toHexString(map.rest()[sky * 16 + block]), "the game's own map is everybody else's");
            }
        }
        return map.walls()[LAMPS];
    }

    @Test
    @DisplayName("until the pass knows where the light gets to, her rooms are lit as they are without it")
    void noDarkerBeforeThePassCanPaint() {
        int without = WarpRoomLight.texel(GREY, LAMPS, 0, transit, false);
        for (int tick = 0; tick < 60; tick++) {
            map.tick(true, false);
            assertEquals(Integer.toHexString(without), Integer.toHexString(written()), "tick " + tick);
            assertEquals(0, map.share());
        }
    }

    @Test
    @DisplayName("then the pass comes in over half a second, as much of it as the walls have sunk for it")
    void thePassComesInByDegrees() {
        int from = green(WarpRoomLight.texel(GREY, LAMPS, 0, transit, false));
        int to = green(WarpRoomLight.texel(GREY, LAMPS, 0, transit, true));
        assertTrue(from - to > 20, from + " and " + to + " are far apart");
        float share = 0;
        int before = from;
        for (int tick = 1; tick <= WarpLightMap.FADE_TICKS; tick++) {
            map.tick(true, true);
            int now = green(written());
            assertTrue(map.share() > share && map.share() - share < .2, "tick " + tick + ": " + map.share());
            assertTrue(now <= before && before - now <= (from - to) * .2 + 1, "tick " + tick + ": " + now);
            assertEquals(from + (to - from) * map.share(), now, 1, "tick " + tick);
            share = map.share();
            before = now;
        }
        assertEquals(1, share);
        assertEquals(to, before);
        map.tick(false, true);
        assertEquals(from, green(written()), "Fast graphics, or a shader pack: the pass is off, and so is its dark");
        assertEquals(0, map.share());
    }

    /** The pass runs before crew, the player's hand and the glass are drawn, and leaves those as they are. */
    @Test
    @DisplayName("who stands in a lit room is not drawn by the light its walls have sunk to")
    void crewAreNoBlackShapes() {
        for (int tick = 0; tick < WarpLightMap.FADE_TICKS; tick++) {
            map.tick(true, true);
        }
        written();
        for (int lamps = 0; lamps < 16; lamps++) {
            int walls = green(map.walls()[lamps]);
            int rest = green(map.rest()[lamps]);
            assertEquals(green(WarpRoomLight.texel(GREY, lamps, 0, transit, true)), walls, "the walls have sunk");
            assertEquals(green(WarpRoomLight.texel(GREY, lamps, 0, transit, false)), rest, "crew, lamps " + lamps);
            assertTrue(rest > walls + 15, "lamps " + lamps + ": " + rest + " and " + walls);
        }
        assertEquals(GREY, map.rest()[15 * 16 + 15], "what always shines does");
    }

    /** Behind the pause menu the game leaves its map as it is and the picture goes on. */
    @Test
    @DisplayName("the pass paints for the map the game wrote last, not for one it has yet to write")
    void neverAheadOfTheMap() {
        map.tick(true, true);
        written();
        float share = map.share();
        for (int tick = 0; tick < 20; tick++) {
            map.tick(true, true);
        }
        assertEquals(share, map.share());
        written();
        assertEquals(1, map.share());
    }

    @Test
    @DisplayName("what is left of a wall's own light is what the pass undoes")
    void left() {
        for (float painted : new float[] {0, .3f, 1}) {
            float own = 0;
            for (int channel = 0; channel < 3; channel++) {
                int plain = WarpRoomLight.texel(GREY, LAMPS, 0, transit, false) >>> channel * 8 & 255;
                int sunk = WarpRoomLight.texel(GREY, LAMPS, 0, transit, true) >>> channel * 8 & 255;
                own += (plain + (sunk - plain) * painted) / 0x80 / 3;
            }
            assertEquals(own, WarpRoomLight.left(transit, LAMPS, painted), .1, "painted " + painted);
        }
        assertEquals(WarpRoomLight.left(transit, LAMPS), WarpRoomLight.left(transit, LAMPS, 1), 1e-6);
    }

    private static int green(int colour) {
        return colour >> 8 & 255;
    }
}
