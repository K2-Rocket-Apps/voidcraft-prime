package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.BreachPlace.Scene;
import dev.voidcraft.client.warp.BreachShots.From;
import dev.voidcraft.client.warp.BreachShots.Stage;
import dev.voidcraft.client.warp.WarpShots.Angle;
import dev.voidcraft.client.warp.WarpShots.Shot;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The three views of a break-in: none of them from inside a hull, none from outside a tunnel. */
class BreachShotsTest {

    private static final double[][] SHIPS = {{18, 9, 48}, {60, 25, 40}, {90, 60, 300}, {40, 30, 520}};

    private static Stage stage(Scene s, boolean chaser, double q) {
        double[] guest = BreachPlace.at(s, q);
        double[] zero = chaser ? guest : new double[3];
        double[] back = {-zero[0], -zero[1], -zero[2]};
        return new Stage(s, chaser, back, less(guest, zero), less(BreachPlace.hole(s), zero), back);
    }

    private static double[] less(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static boolean inside(double[] eye, double[] at, double[] size) {
        for (int a = 0; a < 3; a++) {
            if (Math.abs(eye[a] - at[a]) > size[a] / 2 + 1) {
                return false;
            }
        }
        return true;
    }

    @Test
    void theCameraIsNeverInAHullNorOutsideTheTunnel() {
        for (Scene s : BreachPlaceTest.scenes()) {
            for (boolean chaser : new boolean[] {true, false}) {
                for (Angle angle : Angle.values()) {
                    for (double q = BreachFilm.FIRST; q < BreachShots.OVER; q += 0.1) {
                        Stage stage = stage(s, chaser, q);
                        Shot shot = BreachShots.shot(angle, stage, q);
                        if (shot == null) {
                            assertTrue(chaser && s.way() == Warp.Kind.TRANSWARP && q < 0);
                            continue;
                        }
                        String what = s.way() + " side " + s.side() + " " + angle + " chaser " + chaser + " at " + q
                                + " host " + s.host()[2] + " guest " + s.guest()[2];
                        assertTrue(!inside(shot.eye(), stage.host(), s.host()), "in the host: " + what);
                        boolean there = s.way() != Warp.Kind.TRANSWARP || q >= 0;
                        assertTrue(!there || !inside(shot.eye(), stage.guest(), s.guest()), "in the guest: " + what);
                        if (s.way() == Warp.Kind.TRANSWARP) {
                            assertTrue(Math.hypot(shot.eye()[0] - stage.middle()[0], shot.eye()[1]
                                    - stage.middle()[1]) <= s.round() * 0.83, "outside the tunnel: " + what);
                        }
                        double[] d = less(shot.at(), shot.eye());
                        assertTrue(Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]) > 5, "looks nowhere: " + what);
                    }
                }
            }
        }
    }

    /** What the camera is doing: where it is cut to, and whether it is in its own tunnel or not there at all. */
    private static String cut(Angle angle, Scene s, boolean chaser, double q) {
        boolean behindTheWall = s.way() == Warp.Kind.TRANSWARP && q < 0;
        return BreachShots.from(angle, chaser, q) + " " + behindTheWall + " "
                + (q < BreachFilm.FIRST || q > BreachShots.OVER);
    }

    /**
     * Every jump of the eye or of what it looks at, other than at a cut, over every drive and side and a big and a
     * small ship either way round, from both crews and at every angle.
     *
     * @param only which shots to look at
     */
    private static List<String> jumps(java.util.function.BiPredicate<Scene, Angle> only) {
        int[][] pairs = {{0, 2}, {2, 0}, {1, 3}, {3, 1}, {0, 3}};
        List<String> jumps = new ArrayList<>();
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int side = 0; side < 3; side++) {
                for (int[] pair : pairs) {
                    double[] host = SHIPS[pair[0]];
                    double[] guest = SHIPS[pair[1]];
                    Scene s = new Scene(way, side, host, guest, BreachPlace.round(way, side, host, guest),
                            BreachPlace.rest(side, host, guest));
                    for (boolean chaser : new boolean[] {true, false}) {
                        for (Angle angle : Angle.values()) {
                            double dt = 0.05;
                            for (double q = BreachFilm.FIRST; q + dt < BreachShots.OVER; q += dt) {
                                if (!only.test(s, angle) && !(angle == Angle.MOVIE && only.test(s, Angle.SIDE)
                                        && BreachShots.from(angle, chaser, q) == From.OUTSIDE)) {
                                    continue;
                                }
                                if (!cut(angle, s, chaser, q).equals(cut(angle, s, chaser, q + dt))
                                        || BreachShots.shot(angle, stage(s, chaser, q), q) == null) {
                                    continue;
                                }
                                String what = way + " side " + side + " " + angle + " chaser " + chaser + " host "
                                        + host[2] + " guest " + guest[2] + " near " + q;
                                double eye = BreachPlaceTest.narrowed(
                                        k -> BreachShots.shot(angle, stage(s, chaser, k), k).eye(), q, q + dt);
                                double at = BreachPlaceTest.narrowed(
                                        k -> BreachShots.shot(angle, stage(s, chaser, k), k).at(), q, q + dt);
                                if (eye >= 1e-3 || at >= 1e-3) {
                                    jumps.add(String.format("eye %.2f m, at %.2f m: %s", eye, at, what));
                                }
                            }
                        }
                    }
                }
            }
        }
        return jumps;
    }

    @Test
    void theCameraOnlyJumpsWhereItCuts() {
        List<String> jumps = jumps((s, angle) -> true);
        assertTrue(jumps.isEmpty(), jumps.size() + " jumps:\n" + String.join("\n", jumps));
    }


    @Test
    void theMovieCutsAndTheHeldAnglesStay() {
        assertEquals(From.OUTSIDE, BreachShots.from(Angle.MOVIE, true, -4));
        assertEquals(From.CHASER, BreachShots.from(Angle.MOVIE, true, -1));
        assertEquals(From.TARGET, BreachShots.from(Angle.MOVIE, false, -1));
        assertEquals(From.OUTSIDE, BreachShots.from(Angle.MOVIE, false, 0));
        assertEquals(From.WIDE, BreachShots.from(Angle.MOVIE, false, 4));
        for (double q = -5; q < 7; q += 0.5) {
            assertEquals(From.CHASER, BreachShots.from(Angle.BEHIND, false, q));
            assertEquals(From.TARGET, BreachShots.from(Angle.FRONT, true, q));
            assertEquals(From.OUTSIDE, BreachShots.from(Angle.SIDE, true, q));
        }
    }

    @Test
    void theCameraGoesBackToTheWarpBeforeAndAfter() {
        Scene s = BreachPlaceTest.scenes().get(0);
        assertNull(BreachShots.shot(Angle.MOVIE, stage(s, false, 0), BreachFilm.FIRST - 0.1));
        assertNull(BreachShots.shot(Angle.MOVIE, stage(s, false, 0), BreachShots.OVER + 0.1));
        assertNotNull(BreachShots.shot(Angle.MOVIE, stage(s, false, 0), 0));
    }
}
