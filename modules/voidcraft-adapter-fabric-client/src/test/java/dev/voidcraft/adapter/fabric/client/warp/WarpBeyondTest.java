package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A warp kilometres off, past the end of the view: drawn whole, in proportion, and without a hold on the screen. */
class WarpBeyondTest {

    @Test
    @DisplayName("a ship in the view stays in it, however big she is, and one wholly past its end does not")
    void onlyWhatIsWhollyPastTheEndIsBeyondIt() {
        assertFalse(MovieOutside.beyond(300, 512, 2048), "beside the biggest there is");
        assertFalse(MovieOutside.beyond(2400, 512, 2048), "her near end is still in the view");
        assertTrue(MovieOutside.beyond(2500, 512, 2048));
        assertTrue(MovieOutside.beyond(10_000, 60, 2048));
        assertFalse(MovieOutside.beyond(10_000, 60, Double.NaN), "a view with no end cuts nothing off");
    }

    @Test
    @DisplayName("the range holds her trail both ways and never reaches the eye")
    void theRangeHoldsHerTrail() {
        assertArrayEquals(new double[] {10_000 - 850, 10_850}, MovieOutside.range(10_000, 10), 1e-9);
        double[] big = MovieOutside.range(4_000, 523);
        assertEquals(200, big[0], 1e-9);
        assertTrue(big[1] > 4_000 + 70 * 523);
    }

    @Test
    @DisplayName("a light past the end is brought in along the line of sight, smaller by as much, so it looks the same")
    void whatIsPastTheEndIsBroughtIn() {
        double[] v = {9, 3_000, 4_000, 0, 9};
        double k = WarpGpu.within(v, 1, 2_000);
        assertEquals(0.4, k, 1e-12);
        assertArrayEquals(new double[] {9, 1_200, 1_600, 0, 9}, v, 1e-9);
        assertEquals(1, WarpGpu.within(v, 1, 2_001), "one in reach is left where it is");
        assertEquals(1, WarpGpu.within(v, 1, Double.NaN));
        assertArrayEquals(new double[] {9, 1_200, 1_600, 0, 9}, v, 1e-9);
    }

    @Test
    @DisplayName("strings are the Movie's near her and thin with her far off, but never to nothing")
    void stringsThinWithHer() {
        assertEquals(1, WarpGpu.thin(new double[] {0, 0, 1_000}, 100));
        assertEquals(0.5, WarpGpu.thin(new double[] {0, 0, 2_400}, 100), 1e-12);
        assertEquals(0.25, WarpGpu.thin(new double[] {0, 16_000, 0}, 40), 1e-12);
    }

    @Test
    @DisplayName("a warp near by has the whole screen's corners, one far off none of them")
    void aFarWarpLeavesTheScreenAlone() {
        assertEquals(1, WarpLight.nearness(new double[] {0, 0, 1_400}, 100), 1e-12);
        double half = WarpLight.nearness(new double[] {2_700, 0, 0}, 100);
        assertTrue(half > 0.3 && half < 0.7, "got " + half);
        assertEquals(0, WarpLight.nearness(new double[] {0, 0, 10_000}, 60), 1e-12);
    }

    @Test
    @DisplayName("the ordinary warp lights her amber as she gathers and flashes at the snap, softly if asked")
    void theOrdinaryWarpLightsHer() {
        assertArrayEquals(new float[3], MovieOutside.ordinaryShine(-5, true, false), 1e-6f);
        float[] gathered = MovieOutside.ordinaryShine(-1, true, false);
        assertEquals(0.5f, gathered[0], 1e-6f);
        assertTrue(gathered[0] > gathered[1] && gathered[1] > gathered[2], "amber");
        float bright = MovieOutside.ordinaryShine(0.1, true, false)[0];
        float soft = MovieOutside.ordinaryShine(0.1, true, true)[0];
        assertTrue(bright > 3 && soft < 1.3f, bright + " and " + soft);
    }
}
