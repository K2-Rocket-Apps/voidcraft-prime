package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WarpShotsTest {

    private static final double LA = 60;

    @Test
    void aHeldAngleStandsWhereTheMoviesCameraStands() {
        for (WarpShots.Angle angle : WarpShots.Angle.values()) {
            if (angle != WarpShots.Angle.MOVIE) {
                assertEquals(2.91 * LA, length(WarpShots.held(angle, LA).eye()), 1e-9);
            }
        }
        assertTrue(WarpShots.held(WarpShots.Angle.BEHIND, LA).eye()[2] < 0);
        assertEquals(1.8, WarpShots.toward(WarpShots.Angle.SIDE, 3.6, 0, Double.NaN), 1e-9);
        assertEquals(0, WarpShots.toward(WarpShots.Angle.SIDE, -3.8, Double.NaN, 3), 1e-9, "she is watched again");
        assertEquals(0, WarpShots.toward(WarpShots.Angle.FRONT, 3.6, 0, Double.NaN), 1e-9);
        assertEquals(3 / 1.9, WarpShots.back(WarpShots.Angle.SIDE, 3.6, 0, Double.NaN), 1e-9);
        assertEquals(1, WarpShots.back(WarpShots.Angle.SIDE, 3.6, -3.4, Double.NaN), 1e-9, "she is watched as before");
        assertEquals(1, WarpShots.back(WarpShots.Angle.SIDE, 1, 0, Double.NaN), 1e-9, "never closer than she was");
        assertEquals(1, WarpShots.back(WarpShots.Angle.BEHIND, 3.6, 0, Double.NaN), 1e-9);
        assertEquals(WarpShots.Angle.ABOVE, WarpShots.Angle.MOVIE.next(-1));
        assertEquals(WarpShots.Angle.MOVIE, WarpShots.Angle.ABOVE.next(1));
    }

    @Test
    void aTripAsLongAsTheMoviesHasItsSixShotsAndAShortOneFewer() {
        assertEquals(6, cuts(31));
        assertTrue(cuts(9) <= 2, "no flicker of cuts on a short jump");
        assertTrue(cuts(120) >= 15, "and a long one goes round them again");
    }

    @Test
    void theCameraNeverStandsInsideHer() {
        // Her hull as the Endeavour is: as long as LA, a third as broad, a fifth as high.
        for (double t = 0; t < 31; t += 0.05) {
            outside(WarpShots.underWay(t, 31 - t, WarpMotion.sway(t, true), LA));
            outside(WarpShots.charging(t, LA));
            outside(WarpShots.leaving(t / 6 - 3, LA));
            outside(WarpShots.arriving(t / 6, LA));
        }
    }

    @Test
    void theArrivalOpensWhereTheMovieOpensIt() {
        double r = LA * 0.85 * 2.7 + LA * 0.8;
        assertArrayEquals(new double[] {Math.sin(0.62) * r, LA * 0.85 * 0.4, Math.cos(0.62) * r},
                WarpShots.arriving(0, LA).eye(), 1e-9);
    }

    private static void outside(WarpShots.Shot shot) {
        double[] e = shot.eye();
        assertTrue(Math.abs(e[0]) > LA / 6 + 1 || Math.abs(e[1]) > LA / 10 + 1 || Math.abs(e[2]) > LA / 2 + 1,
                () -> "inside her at " + java.util.Arrays.toString(e));
        assertTrue(length(new double[] {e[0] - shot.at()[0], e[1] - shot.at()[1], e[2] - shot.at()[2]}) > 5);
    }

    private static int cuts(double whole) {
        int cuts = 1;
        double[] last = null;
        for (double t = 0; t < whole; t += 0.02) {
            double[] e = WarpShots.underWay(t, whole - t, new double[4], LA).eye();
            if (last != null && length(new double[] {e[0] - last[0], e[1] - last[1], e[2] - last[2]}) > 15) {
                cuts++;
            }
            last = e;
        }
        return cuts;
    }

    private static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }
}
