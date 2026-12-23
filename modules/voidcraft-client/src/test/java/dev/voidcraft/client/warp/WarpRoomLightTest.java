package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Her rooms' own light sinks for the warp and comes back exactly. */
class WarpRoomLightTest {

    private static final int GREY = 0xFF808080;

    private static WarpConductor.Frame at(WarpVisuals.Stage stage, double t) {
        WarpConductor.Input in = new WarpConductor.Input();
        in.stage = stage;
        in.t = t;
        in.clock = 57 + t;
        in.charge = stage == WarpVisuals.Stage.CHARGE ? t / 14 : 1;
        in.progress = stage == WarpVisuals.Stage.TRANSIT ? t / 34 : stage == WarpVisuals.Stage.EXIT ? 1 : 0;
        in.duration = 34;
        in.turbulence = -1;
        WarpConductor.Frame frame = new WarpConductor.Frame();
        WarpConductor.conduct(in, frame);
        frame.stage = stage;
        frame.shown = stage != WarpVisuals.Stage.NONE;
        return frame;
    }

    @Test
    @DisplayName("with no warp, and once it is over, every texel is the very number the game chose")
    void untouched() {
        for (WarpConductor.Frame frame : new WarpConductor.Frame[] {new WarpConductor.Frame(),
                at(WarpVisuals.Stage.EXIT, 2.1), at(WarpVisuals.Stage.CHARGE, 0)}) {
            assertEquals(0, WarpRoomLight.hold(frame));
            assertEquals(0, WarpRoomLight.shut(frame));
            for (int block = 0; block < 16; block++) {
                for (int sky = 0; sky < 16; sky++) {
                    int colour = 0xFF000000 | block * 0x101010 + sky * 0x030507;
                    assertEquals(colour, WarpRoomLight.texel(colour, block, sky, frame));
                }
            }
        }
        assertTrue(WarpRoomLight.hold(at(WarpVisuals.Stage.TRANSIT, 12)) > .9, "and it does take hold in transit");
    }

    @Test
    @DisplayName("in transit the room sinks, least under a lamp, and what is always bright stays bright")
    void sinks() {
        WarpConductor.Frame frame = at(WarpVisuals.Stage.TRANSIT, 12);
        int dark = green(WarpRoomLight.texel(GREY, 0, 0, frame));
        int lamp = green(WarpRoomLight.texel(GREY, 15, 0, frame));
        assertTrue(dark < 0x60 && dark > 0x20, "dim, not black: " + dark);
        assertTrue(lamp > dark + 8 && lamp < 0x80, "a lamp still counts: " + lamp);
        assertEquals(GREY, WarpRoomLight.texel(GREY, 15, 15, frame), "full brightness: screens, items in a menu");
        assertEquals(0xFF, WarpRoomLight.texel(GREY, 0, 0, frame) >>> 24);
    }

    @Test
    @DisplayName("in transit an unlit wall is as dark as the approved picture's, so the bore is what lights the room")
    void asDarkAsThePicture() {
        WarpConductor.Frame frame = at(WarpVisuals.Stage.TRANSIT, 12);
        assertTrue(green(WarpRoomLight.texel(GREY, 0, 0, frame)) < 0x2C, "unlit");
        assertTrue(green(WarpRoomLight.texel(GREY, 15, 0, frame)) < 0x3A, "under a lamp");
        assertEquals(1, WarpRoomLight.left(at(WarpVisuals.Stage.NONE, 0), 0), "and with no warp it is all there");
        assertEquals(.28, WarpRoomLight.left(frame, 0), .02);
    }

    @Test
    @DisplayName("the hold comes in with the charge and never jumps, but for the one shot that ends an exit")
    void smoothly() {
        float before = 0;
        for (int i = 0; i <= 14 * 20; i++) {
            float now = WarpRoomLight.hold(at(WarpVisuals.Stage.CHARGE, i / 20.0));
            assertTrue(now >= before - 1e-6 && now - before < .05, "charge " + i / 20.0 + ": " + now);
            before = now;
        }
        for (int i = 0; i <= 60; i++) {
            float now = WarpRoomLight.hold(at(WarpVisuals.Stage.SPIN, i / 20.0));
            assertTrue(now >= before - 1e-6 && now - before < .12, "spin " + i / 20.0 + ": " + now);
            before = now;
        }
        assertEquals(1, before, .02, "all of it as she fires");
        for (int i = 0; i <= 44; i++) {
            float now = WarpRoomLight.hold(at(WarpVisuals.Stage.EXIT, i / 20.0));
            assertTrue(now <= before + 1e-6 && before - now < .2, "exit " + i / 20.0 + ": " + now);
            before = now;
        }
        assertEquals(0, before);
    }

    @Test
    @DisplayName("the sun stops lighting her hull as the bore shuts it out")
    void sun() {
        assertTrue(WarpRoomLight.shut(at(WarpVisuals.Stage.CHARGE, 3)) < .5);
        assertEquals(1, WarpRoomLight.shut(at(WarpVisuals.Stage.TRANSIT, 12)));
        assertEquals(0, WarpRoomLight.shut(at(WarpVisuals.Stage.EXIT, 1.2)), .5);
    }

    private static int green(int colour) {
        return colour >> 8 & 255;
    }
}
