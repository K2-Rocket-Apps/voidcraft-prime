package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Issue #43's effects overhaul: the warp effects' palettes and the arithmetic the sky and the screen share. */
class WarpPaletteTest {

    @Test
    void eachWarpHasItsOwnPaletteAndColourSafeWins() {
        assertArrayEquals(WarpPalette.NORMAL, WarpPalette.of(false, false, 0));
        assertArrayEquals(WarpPalette.EMERGENCY, WarpPalette.of(true, false, 0));
        assertArrayEquals(WarpPalette.COLOR_SAFE, WarpPalette.of(true, true, 1), "colour-safe wins, unreddened");
        assertNotSame(WarpPalette.NORMAL[0], WarpPalette.of(false, false, 0)[0], "callers get fresh arrays");
    }

    @Test
    void turbulencePullsTheColoursTowardTheEmergencysButNeverAllTheWay() {
        int[] calm = WarpPalette.of(false, false, 0)[2];
        int[] shaken = WarpPalette.of(false, false, 1)[2];
        int[] red = WarpPalette.EMERGENCY[2];
        assertTrue(shaken[0] > calm[0] && shaken[0] < red[0], "redder, short of the emergency's red");
        assertArrayEquals(WarpPalette.of(false, false, 0.875), WarpPalette.of(false, false, 5), "capped at 70%");
    }

    @Test
    void theHashIsStableAndSpreadOverTheUnitInterval() {
        assertEquals(WarpPalette.hash(17, 3), WarpPalette.hash(17, 3));
        double sum = 0;
        int n = 20_000;
        for (int i = 0; i < n; i++) {
            double h = WarpPalette.hash(i, 1);
            assertTrue(h >= 0 && h < 1, "in [0, 1): " + h);
            sum += h;
        }
        assertEquals(0.5, sum / n, 0.01, "about evenly spread");
        // The browser prototype's hash: Math.imul is Java's int multiplication, so the streaks are the same streaks.
        assertEquals(hashLikeJavaScript(12345, 7), WarpPalette.hash(12345, 7), 0);
    }

    @Test
    void smoothstepMixAndAlpha() {
        assertEquals(0, WarpPalette.smooth(0, 10, -1));
        assertEquals(1, WarpPalette.smooth(0, 10, 11));
        assertEquals(0.5, WarpPalette.smooth(0, 10, 5), 1e-12);
        assertEquals(1, WarpPalette.smooth(300, 210, 100), "a step down runs the other way");
        assertArrayEquals(new int[] {128, 128, 128}, WarpPalette.mix(new int[] {0, 0, 0}, new int[] {255, 255, 255},
                0.5));
        assertEquals(255, WarpPalette.byteOf(2));
        assertEquals(0, WarpPalette.byteOf(-1));
    }

    /** The prototype's hash written out with longs, as a JavaScript engine computes Math.imul. */
    private static double hashLikeJavaScript(int index, int channel) {
        long h = ((long) index * 0x9E3779B1L + (long) channel * 0x85EBCA77L) & 0xFFFFFFFFL;
        h ^= h >>> 15;
        h = (h * 0x2C1B3C6DL) & 0xFFFFFFFFL;
        h ^= h >>> 12;
        h = (h * 0x297A2D39L) & 0xFFFFFFFFL;
        h ^= h >>> 15;
        return h / 4294967296.0;
    }
}
