package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The cameras of a chase, against the Movie's own. */
class ChaseShotsTest {

    @Test
    void everyCameraStandsWhereTheMovieHasIt() {
        int looked = 0;
        for (MovieChase.Row row : MovieChase.rows()) {
            if (!row.ship()) {
                WarpShots.Angle angle = row.who().equals("auto") ? WarpShots.Angle.MOVIE
                        : WarpShots.Angle.valueOf(row.who().toUpperCase(Locale.ROOT));
                WarpShots.Shot s = ChaseShots.movie(angle, MovieChase.chase(row.way(), row.cast()).scene(row.t()),
                        row.t());
                double[] v = row.v();
                assertArrayEquals(new double[] {v[0], v[1], v[2]}, s.eye(), 0.005, row + ": where it is");
                assertArrayEquals(new double[] {v[3], v[4], v[5]}, s.at(), 0.005, row + ": what it looks at");
                assertArrayEquals(new double[] {v[6]}, new double[] {s.roll()}, 1e-4, row + ": its roll");
                looked++;
            }
        }
        assertTrue(looked > 500, "only " + looked + " shots compared");
    }

    @Test
    void theEyeIsNeverInsideAHull() {
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (WarpShots.Angle angle : WarpShots.Angle.values()) {
                    for (double t = 0; t < ChaseRoad.END; t += 0.1) {
                        ChaseShots.Scene scene = chase.scene(t);
                        WarpShots.Shot s = ChaseShots.shot(angle, scene, false, t);
                        if (s == null) {
                            continue;
                        }
                        String when = way + " cast " + cast + " " + angle + " at " + t;
                        for (double x : s.eye()) {
                            assertTrue(Double.isFinite(x), when);
                        }
                        double[] h = chase.stage().host();
                        assertFalse(Math.abs(s.eye()[0]) < h[0] / 2 && Math.abs(s.eye()[1]) < h[1] / 2
                                && Math.abs(s.eye()[2]) < h[2] / 2, when + ": inside the chased ship");
                    }
                }
            }
        }
    }

    @Test
    void whileTheSecondTunnelComesBothAreSeen() {
        for (int cast = 0; cast < MovieChase.casts(); cast++) {
            MovieChase.Chase chase = MovieChase.chase(Warp.Kind.TRANSWARP, cast);
            for (double t = 4.7; t < 11.3; t += 0.2) {
                assertTrue(ChaseShots.outside(WarpShots.Angle.MOVIE, Warp.Kind.TRANSWARP, false, t), "outside at " + t);
                WarpShots.Shot s = ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t), false, t);
                double[] hole = chase.roads().get(0).hole();
                double[] away = chase.roads().get(0).away();
                double head = ChaseRoad.head(t) * chase.stage().length();
                double[] front = {hole[0] + away[0] * head, hole[1] + away[1] * head, hole[2] + away[2] * head};
                // The picture is about 74 degrees wide.
                assertTrue(off(s, hole) < 37, "cast " + cast + " at " + t + ": where it will come in, " + off(s, hole));
                assertTrue(off(s, front) < 37, "cast " + cast + " at " + t + ": its head, " + off(s, front));
            }
        }
    }

    @Test
    void theCameraThatShowsBothDoesNotJerk() {
        for (int cast = 0; cast < MovieChase.casts(); cast++) {
            MovieChase.Chase chase = MovieChase.chase(Warp.Kind.TRANSWARP, cast);
            // One shot; it cuts at 10.2.
            for (double t = 4.7; t < 10.05; t += 0.05) {
                double[] a = eye(chase, t - 0.05);
                double[] b = eye(chase, t);
                double[] c = eye(chase, t + 0.05);
                double turn = Math.hypot(Math.hypot(a[0] - 2 * b[0] + c[0], a[1] - 2 * b[1] + c[1]),
                        a[2] - 2 * b[2] + c[2]);
                assertTrue(turn < chase.stage().longest() * 0.05, "cast " + cast + " at " + t + ": " + turn);
            }
        }
    }

    private static double[] eye(MovieChase.Chase chase, double t) {
        return ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t), false, t).eye();
    }

    /** How far from the middle of the picture a place is, degrees. */
    private static double off(WarpShots.Shot s, double[] at) {
        double dot = 0;
        double a = 0;
        double b = 0;
        for (int i = 0; i < 3; i++) {
            double x = s.at()[i] - s.eye()[i];
            double y = at[i] - s.eye()[i];
            dot += x * y;
            a += x * x;
            b += y * y;
        }
        return Math.toDegrees(Math.acos(Math.min(1, dot / Math.sqrt(a * b))));
    }

    @Test
    void itIsOverWhenTheFilmIs() {
        MovieChase.Chase chase = MovieChase.chase(Warp.Kind.NORMAL, 0);
        assertNotNull(ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(10), false, 10));
        assertNull(ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(ChaseRoad.END + 1), false, ChaseRoad.END + 1));
    }
}
