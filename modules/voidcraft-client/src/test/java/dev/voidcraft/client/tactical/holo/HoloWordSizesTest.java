package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HoloWordSizesTest {

    /** Window width, height and the game's automatic GUI scale there. */
    private static final int[][] WINDOWS = {{960, 540, 2}, {1280, 720, 3}, {1600, 900, 3}, {1920, 1080, 4},
        {2560, 1440, 6}, {1366, 768, 3}, {1920, 1080, 2}};

    @Test
    void everySizeIsWholeRealPixelsAtEveryCommonWindow() {
        for (int[] window : WINDOWS) {
            HoloLayout layout = HoloLayout.of(window[0], window[1], window[2]);
            HoloWordSizes sizes = HoloWordSizes.of(layout.unit());
            String at = window[0] + "x" + window[1] + " at GUI scale " + window[2];
            for (double size : new double[] {sizes.caption(), sizes.key(), sizes.title(), 1.0, 2.0}) {
                double real = size * layout.unit();
                assertEquals(Math.rint(real), real, 1.0e-9, at + ": " + size + " units is not whole real pixels");
                assertTrue(real >= 1.0 - 1.0e-9, at + ": a size under one real pixel");
            }
            assertTrue(sizes.caption() <= sizes.key() && sizes.key() <= 1.0, at + ": a key outgrows the data");
        }
    }

    @Test
    void theOwnerSamplesHold() {
        assertReal(1280, 720, 3, 1, 2, 3);
        assertReal(1920, 1080, 4, 2, 2, 5);
        assertReal(960, 540, 2, 1, 1, 2);
    }

    @Test
    void belowTheSmallestLayoutCaptionsAndKeysTakeTheDataSize() {
        HoloLayout layout = HoloLayout.of(480, 270, 1);
        assertTrue(layout.unit() < 1.0);
        assertEquals(new HoloWordSizes(1.0, 1.0, 1.5), HoloWordSizes.of(layout.unit()));
    }

    private static void assertReal(int width, int height, int gui, int caption, int key, int title) {
        HoloLayout layout = HoloLayout.of(width, height, gui);
        HoloWordSizes sizes = HoloWordSizes.of(layout.unit());
        assertEquals(caption, sizes.caption() * layout.unit(), 1.0e-9, "caption");
        assertEquals(key, sizes.key() * layout.unit(), 1.0e-9, "key");
        assertEquals(title, sizes.title() * layout.unit(), 1.0e-9, "title");
    }
}
