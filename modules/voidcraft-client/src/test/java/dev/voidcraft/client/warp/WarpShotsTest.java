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

    private static final double[][] PLACES = {{0, 0, 0}, {1.25, .16, -.5}, {-1.25, -.12, -.6}, {.66, .86, -1.35},
        {-.66, -.82, -1.45}, {1.9, -.5, -2.1}, {-1.9, .55, -2.2}};

    private static WarpShots.Flock group(int ships, int own) {
        java.util.List<double[]> places = new java.util.ArrayList<>();
        for (int n = 0; n < ships; n++) {
            double[] p = new double[3];
            for (int a = 0; a < 3; a++) {
                p[a] = (PLACES[n][a] - PLACES[own][a]) * LA;
            }
            places.add(p);
        }
        return WarpShots.Flock.of(LA, places);
    }

    @Test
    void aGroupIsAsBigToTheCameraAsTheMoviesIs() {
        assertEquals(0.85 * LA, WarpShots.Flock.alone(LA).g(), 1e-9);
        assertEquals(1.7 * LA, group(2, 0).g(), 1e-9, "two of them");
        assertTrue(group(5, 0).g() >= 1.95 * LA - 1e-9);
        assertTrue(group(7, 0).g() > group(5, 0).g(), "seven take more room than five");
        assertEquals(2.7 * LA, group(3, 0).tunnel(), 1e-9);
    }

    @Test
    void allOfAGroupIsInTheWidePicturesOfIt() {
        for (int own : new int[] {0, 3, 6}) {
            WarpShots.Flock f = group(7, own);
            WarpShots.Shot[] wide = {WarpShots.charging(4, f), WarpShots.arriving(1, f),
                WarpShots.held(WarpShots.Angle.SIDE, f), WarpShots.held(WarpShots.Angle.FRONT, f),
                WarpShots.held(WarpShots.Angle.ABOVE, f), WarpShots.underWay(1, 30, new double[3], f)};
            for (int s = 0; s < wide.length; s++) {
                for (int n = 0; n < 7; n++) {
                    double[] p = new double[3];
                    for (int a = 0; a < 3; a++) {
                        p[a] = (PLACES[n][a] - PLACES[own][a]) * LA;
                    }
                    // The Movie's 46 degrees high on a screen of 16 to 9: 74 degrees across, 40 off its middle.
                    double off = angle(wide[s], p);
                    int shot = s;
                    int ship = n;
                    assertTrue(off < 40, () -> "shot " + shot + " has ship " + ship + " " + off + " degrees off");
                }
            }
        }
    }

    @Test
    void theCameraIsNeverInsideAnyShipOfAGroup() {
        for (int own : new int[] {0, 4}) {
            WarpShots.Flock f = group(5, own);
            for (double t = 0; t < 31; t += 0.05) {
                clear(WarpShots.underWay(t, 31 - t, WarpMotion.sway(t, true), f), own, t);
                clear(WarpShots.tunnel(t, 31 - t, TranswarpMotion.underWay(t, 1, false), f), own, t);
                clear(WarpShots.stream(t, 31 - t, RiptideMotion.underWay(t, t, 1, 1, false), f), own, t);
                clear(WarpShots.leaving(t / 6 - 3, f), own, t);
                clear(WarpShots.arriving(t / 6, f), own, t);
            }
        }
    }

    @Test
    void aGroupIsTakenInSmoothly() {
        WarpShots.Flock one = WarpShots.Flock.alone(LA);
        WarpShots.Flock all = group(5, 2);
        assertEquals(one.g(), WarpShots.Flock.mix(one, all, 0).g(), 1e-9);
        assertEquals(all.g(), WarpShots.Flock.mix(one, all, 1).g(), 1e-9);
        assertArrayEquals(all.centre(), WarpShots.Flock.mix(one, all, 1).centre(), 1e-9);
        assertEquals(0.5, WarpShots.Flock.mix(one, all, 0.5).many(), 1e-9);
    }

    private static double angle(WarpShots.Shot shot, double[] p) {
        double dot = 0;
        double a2 = 0;
        double b2 = 0;
        for (int a = 0; a < 3; a++) {
            double u = shot.at()[a] - shot.eye()[a];
            double v = p[a] - shot.eye()[a];
            dot += u * v;
            a2 += u * u;
            b2 += v * v;
        }
        return Math.toDegrees(Math.acos(dot / Math.sqrt(a2 * b2)));
    }

    private static void clear(WarpShots.Shot shot, int own, double t) {
        for (int n = 0; n < 5; n++) {
            double x = shot.eye()[0] - (PLACES[n][0] - PLACES[own][0]) * LA;
            double y = shot.eye()[1] - (PLACES[n][1] - PLACES[own][1]) * LA;
            double z = shot.eye()[2] - (PLACES[n][2] - PLACES[own][2]) * LA;
            int ship = n;
            assertTrue(Math.abs(x) > LA / 6 || Math.abs(y) > LA / 10 || Math.abs(z) > LA / 2,
                    () -> "inside ship " + ship + " of " + own + "'s group at " + t);
        }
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
