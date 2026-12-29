package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The turbulence's own clock: the warning, the three blows, breaking clear, and nothing outside it. */
class TurbulenceMotionTest {

    private static final long[] SEEDS = {0, 1, -1, 42, Long.MAX_VALUE, Long.MIN_VALUE, 0x5DEECE66DL};

    @Test
    void itIsNeverNotANumber() {
        for (long seed : SEEDS) {
            for (boolean calm : new boolean[] {false, true}) {
                for (double q = -4; q <= 10; q += 0.01) {
                    assertFinite(TurbulenceMotion.at(q, seed, calm), q, seed);
                }
                assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(Double.NaN, seed, calm));
                assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(Double.POSITIVE_INFINITY, seed, calm));
                assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(Double.NEGATIVE_INFINITY, seed, calm));
                for (int i = 0; i < TurbulenceMotion.blows(); i++) {
                    TurbulenceMotion.Blow blow = TurbulenceMotion.blow(i, 1.0, seed);
                    assertTrue(Double.isFinite(blow.side()) && Double.isFinite(blow.age()), "blow " + i + " " + seed);
                }
            }
        }
    }

    @Test
    void outsideItsTimeThereIsNothingOfIt() {
        for (long seed : SEEDS) {
            assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(-TurbulenceMotion.WARNING, seed, false));
            assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(-30, seed, false));
            assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(TurbulenceMotion.END, seed, false));
            assertSame(TurbulenceMotion.Frame.NONE, TurbulenceMotion.at(60, seed, true));
        }
        TurbulenceMotion.Frame warned = TurbulenceMotion.at(-TurbulenceMotion.WARNING + 0.5, 7, false);
        assertTrue(warned.strain() > 0, "the lane shakes while it comes in sight");
        assertTrue(warned.front() > 0 && warned.front() < 1, "its front is on its way");
    }

    @Test
    void calmSheIsNotThrownAbout() {
        for (long seed : SEEDS) {
            for (double q = -2.3; q < TurbulenceMotion.END; q += 0.05) {
                TurbulenceMotion.Frame calm = TurbulenceMotion.at(q, seed, true);
                TurbulenceMotion.Frame full = TurbulenceMotion.at(q, seed, false);
                assertEquals(0, calm.right(), 0);
                assertEquals(0, calm.up(), 0);
                assertEquals(0, calm.along(), 0);
                assertEquals(0, calm.yaw(), 0);
                assertEquals(0, calm.pitch(), 0);
                assertEquals(0, calm.roll(), 0);
                assertEquals(0, calm.strain(), 0);
                assertEquals(full.flash() * 0.33, calm.flash(), 1e-12, "a third of the light at " + q);
            }
        }
    }

    @Test
    void theBlowsLandWhenItSays() {
        double[] at = {0, 1.75, 3.9};
        for (long seed : SEEDS) {
            for (int i = 0; i < at.length; i++) {
                double before = TurbulenceMotion.at(at[i] - 0.02, seed, false).flash();
                double after = TurbulenceMotion.at(at[i] + 0.001, seed, false).flash();
                assertTrue(after > before + 0.5, "blow " + i + " lights her at " + at[i] + " (" + before + " to "
                        + after + ")");
                assertEquals(0, TurbulenceMotion.blow(i, at[i], seed).age(), 1e-12);
            }
            assertEquals(0, TurbulenceMotion.at(-0.01, seed, false).flash(), 0, "no light before the first blow");
            TurbulenceMotion.Frame struck = TurbulenceMotion.at(0.12, seed, false);
            assertTrue(Math.abs(struck.right()) + Math.abs(struck.up()) > 0.01, "the first blow throws her");
        }
        assertEquals(3, TurbulenceMotion.blows());
        assertTrue(TurbulenceMotion.blow(2, 0, 1).power() > TurbulenceMotion.blow(0, 0, 1).power(), "the last hardest");
    }

    private static void assertFinite(TurbulenceMotion.Frame f, double q, long seed) {
        double[] all = {f.storm(), f.front(), f.strain(), f.flash(), f.clear(), f.right(), f.up(), f.along(), f.yaw(),
            f.pitch(), f.roll()};
        for (double v : all) {
            assertTrue(Double.isFinite(v), "at " + q + " seed " + seed + ": " + f);
        }
    }
}
