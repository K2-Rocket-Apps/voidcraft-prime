package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link WarpShots.Flock}: one ship or a group as the Warp camera frames it, and the group forms of the shots. */
class WarpShotsFlockTest {

    private static final double LA = 60;
    /** WarpGroups' places, to her right, up and back, in lengths (bootstrap's, copied: this module cannot see it). */
    private static final double[][] PLACES = {{0, 0, 0}, {1.25, .16, .5}, {-1.25, -.12, .6}, {.66, .86, 1.35},
        {-.66, -.82, 1.45}, {1.9, -.5, 2.1}, {-1.9, .55, 2.2}};
    /** The Warp camera's view, degrees high, and the narrowest picture it is seen in. */
    private static final double FOV = 46;
    private static final double ASPECT = 16.0 / 9;

    @Test
    void fewerThanTwoIsAlone() {
        WarpShots.Flock alone = WarpShots.Flock.alone(LA);
        assertSame(alone, WarpShots.Flock.of(LA, List.of()));
        assertSame(alone, WarpShots.Flock.of(LA, List.of(new double[] {5, 6, 7})));
        assertEquals(LA * 0.85, alone.g(), 1e-12, "the Movie's own size for one ship");
        assertEquals(LA * TranswarpMotion.TUNNEL_RADIUS, alone.tunnel(), 1e-12);
        assertEquals(0, alone.many(), 0);
        assertArrayEquals(new double[3], alone.centre(), 0);
        assertArrayEquals(new double[3], alone.origin(), 0);
    }

    @Test
    void twoAreFramedAboutTheirMiddleAndLedByTheFirst() {
        WarpShots.Flock f = WarpShots.Flock.of(LA, List.of(new double[] {10, 0, 0}, new double[] {50, 6, -20}));
        assertArrayEquals(new double[] {30, 3, -10}, f.centre(), 1e-12);
        assertArrayEquals(new double[] {10, 0, 0}, f.origin(), 1e-12, "the leader's place");
        assertEquals(1, f.many(), 0);
        assertEquals(LA * 1.7, f.g(), 1e-12, "two close ships: the Movie's size");
        assertEquals(LA * 2.7, f.tunnel(), 1e-12);
    }

    @Test
    void moreThanThreeTakeMoreRoom() {
        List<double[]> four = List.of(new double[3], new double[] {1, 0, 0}, new double[] {0, 1, 0},
                new double[] {0, 0, 1});
        assertEquals(LA * 1.95, WarpShots.Flock.of(LA, four).g(), 1e-12);
    }

    @Test
    void aWideGroupIsFramedWide() {
        WarpShots.Flock f = WarpShots.Flock.of(LA, List.of(new double[] {-300, 0, 0}, new double[] {300, 0, 0}));
        assertEquals(300 * 1.56, f.g(), 1e-9);
        assertEquals(600, f.tunnel(), 1e-9, "the tunnel round all of them");
    }

    @Test
    void itKeepsNoneOfTheCallersArrays() {
        double[] lead = {10, 0, 0};
        List<double[]> places = new ArrayList<>(List.of(lead, new double[] {50, 6, -20}));
        WarpShots.Flock f = WarpShots.Flock.of(LA, places);
        lead[0] = 999;
        places.get(1)[1] = 999;
        assertArrayEquals(new double[] {10, 0, 0}, f.origin(), 0);
        assertArrayEquals(new double[] {30, 3, -10}, f.centre(), 1e-12);
    }

    @Test
    void aMixRunsFromOneToTheOther() {
        WarpShots.Flock a = WarpShots.Flock.alone(LA);
        WarpShots.Flock b = WarpShots.Flock.of(LA * 2, List.of(new double[] {0, 0, 0}, new double[] {80, 0, -40}));
        assertFlock(a, WarpShots.Flock.mix(a, b, 0));
        assertFlock(b, WarpShots.Flock.mix(a, b, 1));
        WarpShots.Flock half = WarpShots.Flock.mix(a, b, 0.5);
        assertEquals((a.la() + b.la()) / 2, half.la(), 1e-12);
        assertEquals((a.g() + b.g()) / 2, half.g(), 1e-12);
        assertEquals((a.tunnel() + b.tunnel()) / 2, half.tunnel(), 1e-12);
        assertEquals(0.5, half.many(), 1e-12);
        assertArrayEquals(new double[] {20, 0, -10}, half.centre(), 1e-12);
        half.centre()[0] = 999;
        assertEquals(40, b.centre()[0], 0, "a mix shares no array with what it was made of");
    }

    /** The shots that keep beside her are measured by her, not by the biggest ship of her group. */
    @Test
    void aSmallShipBesideABigOneIsWatchedFromNearHer() {
        double small = 20;
        WarpShots.Flock f = WarpShots.Flock.of(256, List.of(new double[3], new double[] {200, 0, 0})).with(small);
        double trip = 31;
        WarpShots.Shot beside = WarpShots.underWay(trip / 6 * 2.5, trip - trip / 6 * 2.5, new double[3], f);
        assertTrue(Math.sqrt(dot(beside.eye(), beside.eye())) < small * 2, () -> str(beside.eye()));
        assertEquals(small, WarpShots.Flock.mix(f, f, 0.5).own(), 1e-12);
        assertEquals(LA, WarpShots.Flock.alone(LA).own(), 0);
    }

    /** A group's held angle is her own held angle, as big as the group, taken about its middle. */
    @Test
    void aGroupsHeldAngleIsTakenAboutItsMiddle() {
        WarpShots.Flock f =
                new WarpShots.Flock(LA, LA, LA * 0.85, LA * 1.9, new double[3], new double[] {10, 20, 30}, 1);
        for (WarpShots.Angle angle : WarpShots.Angle.values()) {
            if (angle == WarpShots.Angle.MOVIE) {
                continue;
            }
            WarpShots.Shot alone = WarpShots.held(angle, LA);
            WarpShots.Shot group = WarpShots.held(angle, f);
            for (int a = 0; a < 3; a++) {
                assertEquals(alone.eye()[a] + f.centre()[a], group.eye()[a], 1e-9, angle + " eye");
                assertEquals(alone.at()[a] + f.centre()[a], group.at()[a], 1e-9, angle + " at");
            }
        }
    }

    /**
     * Every ship of a group in WarpGroups' places, her own the leader or the last, is in the picture of every shot that
     * takes in the group (under way but its third, the tunnel but its fourth, the spin-up and the held angles), and the
     * eye is never in one of them. The tunnel's third flies past the group: her own ship, at least, stays in it.
     */
    @Test
    void everyShipOfAGroupIsInThePicture() {
        java.util.Set<String> missed = new java.util.TreeSet<>();
        for (int n = 2; n <= PLACES.length; n++) {
            for (int her : new int[] {0, n - 1}) {
                List<double[]> places = places(n, her);
                WarpShots.Flock f = WarpShots.Flock.of(LA, places);
                String group = n + " ships, hers place " + her;
                for (WarpShots.Angle angle : WarpShots.Angle.values()) {
                    if (angle != WarpShots.Angle.MOVIE) {
                        seesAll(WarpShots.held(angle, f), places, group, "held " + angle, missed);
                    }
                }
                for (double s = 0; s <= 30; s += 0.5) {
                    seesAll(WarpShots.charging(s, f), places, group, "spin-up", missed);
                }
                double trip = 31;
                TranswarpMotion.Pose still = new TranswarpMotion.Pose(0, 0, 0, 1, true, 0, 0, 1);
                for (double gone = 0; gone <= trip; gone += 0.1) {
                    int cut = cut(gone, trip);
                    if (cut % 6 != 2) {
                        seesAll(WarpShots.underWay(gone, trip - gone, new double[3], f), places, group,
                                "under way, cut " + cut, missed);
                    }
                    if (cut % 6 != 3) {
                        // The third flies past them, and whichever it passes on its own side goes by out of the
                        // picture: only her own ship has to stay in it.
                        seesAll(WarpShots.tunnel(gone, trip - gone, still, f), cut % 6 == 2 ? List.of(new double[3])
                                : places, group, "tunnel, cut " + cut, missed);
                    }
                }
            }
        }
        assertTrue(missed.isEmpty(), missed.size() + " misses:\n" + String.join("\n", missed));
    }

    private static int cut(double gone, double trip) {
        int cuts = Math.max(1, (int) Math.round(trip / (31.0 / 6)));
        return Math.min(cuts - 1, (int) (Math.max(0, Math.min(1, gone / trip)) * cuts));
    }

    /** Each ship's middle on her axes (right, up, bow) from her middle, leader first, as WarpMates measures them. */
    private static List<double[]> places(int n, int her) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double[] p = PLACES[i];
            double[] h = PLACES[her];
            out.add(new double[] {(p[0] - h[0]) * LA, (p[1] - h[1]) * LA, -(p[2] - h[2]) * LA});
        }
        return out;
    }

    /** Adds to {@code missed} each ship the shot does not see, once a group and a kind of shot. */
    private static void seesAll(WarpShots.Shot shot, List<double[]> places, String group, String kind,
            java.util.Set<String> missed) {
        double[] f = unit(minus(shot.at(), shot.eye()));
        double[] r = unit(cross(f, new double[] {0, 1, 0}));
        double[] u = cross(r, f);
        double tall = Math.tan(Math.toRadians(FOV / 2));
        for (double[] p : places) {
            double[] v = minus(p, shot.eye());
            double z = dot(v, f);
            String at = kind + ": " + group + ", the ship at " + str(p);
            if (Math.sqrt(dot(v, v)) <= LA * 0.5) {
                missed.add(at + " has the eye in her");
            } else if (z <= 0) {
                missed.add(at + " is behind the camera");
            } else if (!(Math.abs(dot(v, u) / z) < tall && Math.abs(dot(v, r) / z) < tall * ASPECT)) {
                missed.add(at + " is out of the picture");
            }
        }
    }

    private static void assertSame(WarpShots.Flock a, WarpShots.Flock b) {
        assertFlock(a, b);
    }

    private static void assertFlock(WarpShots.Flock want, WarpShots.Flock got) {
        assertEquals(want.la(), got.la(), 1e-12);
        assertEquals(want.g(), got.g(), 1e-12);
        assertEquals(want.tunnel(), got.tunnel(), 1e-12);
        assertEquals(want.many(), got.many(), 1e-12);
        assertArrayEquals(want.origin(), got.origin(), 1e-12);
        assertArrayEquals(want.centre(), got.centre(), 1e-12);
    }

    private static String str(double[] p) {
        return String.format("(%.0f, %.0f, %.0f)", p[0], p[1], p[2]);
    }

    private static double[] minus(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] unit(double[] a) {
        double l = Math.sqrt(dot(a, a));
        return new double[] {a[0] / l, a[1] / l, a[2] / l};
    }
}
