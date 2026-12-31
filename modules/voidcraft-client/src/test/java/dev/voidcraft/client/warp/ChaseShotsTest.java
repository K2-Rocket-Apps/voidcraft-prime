package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
                // The Movie's lens from outside is 45.6 degrees at 1: hers opens it, or draws it in.
                assertEquals(v[7], s.zoom(), 1e-5, row + ": its lens");
                looked++;
            }
        }
        assertTrue(looked > 500, "only " + looked + " shots compared");
    }

    /** From her who breaks in it leans as she does, by six tenths, and her crew's lens is a little wider. */
    @Test
    void fromHerWhoComesItLeansWithHer() {
        double most = 0;
        for (Warp.Kind way : new Warp.Kind[] {Warp.Kind.NORMAL, Warp.Kind.RIPTIDE}) {
            MovieChase.Chase chase = MovieChase.chase(way, 0);
            for (double t = 0; t < ChaseRoad.END; t += 0.1) {
                if (ChaseShots.from(way, ChaseShots.Viewer.coming(t), t) == ChaseShots.From.CHASER) {
                    WarpShots.Shot s = ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t),
                            ChaseShots.Viewer.coming(t), t);
                    double lean = Math.asin(chase.roads().get(0).pose(t, false).axes()[0][1]) * 0.6;
                    assertEquals(lean, s.roll(), 1e-9, way + " at " + t);
                    assertEquals(0.47 / 0.42, s.zoom(), 1e-9);
                    most = Math.max(most, Math.abs(lean));
                }
            }
        }
        assertTrue(most > 0.1, "she banks as she comes: " + most);
    }

    /**
     * Who flies the chase is shown her own ship first, whenever it begins, for the Movie's 4.2 s, and never looks out
     * of the ship she is after: the Movie's own cuts for a chase one flies ({@code flyNow}, {@code JC}).
     */
    @Test
    void whoChasesIsShownHerOwnShipFirst() {
        for (Warp.Kind way : Warp.Kind.values()) {
            for (double began = 0; began <= 13.4; began += 0.1) {
                double holds = way == Warp.Kind.TRANSWARP ? Math.min(began + 4.2, ChaseRoad.RIP + 0.6) : began + 4.2;
                double since = began;
                int cuts = 0;
                for (double t = began; t < ChaseRoad.END; t += 0.05) {
                    String when = way + " begun at " + began + ", at " + t;
                    ChaseShots.Viewer her = ChaseShots.Viewer.coming(t - began);
                    ChaseShots.From from = ChaseShots.from(way, her, t);
                    assertTrue(t >= holds || from == ChaseShots.From.CHASER, when + ": her own ship first");
                    assertFalse(from == ChaseShots.From.CHASED, when);
                    assertFalse(ChaseShots.aboardHer(WarpShots.Angle.MOVIE, way, her, t), when);
                    ChaseShots.Viewer then = ChaseShots.Viewer.coming(t - 0.05 - began);
                    if (t > began && from != ChaseShots.from(way, then, t - 0.05)) {
                        assertTrue(t - since > 1.4, when + ": a shot of " + (t - since) + " s is a flash");
                        assertFalse(ChaseShots.cut(WarpShots.Angle.MOVIE, way, her, t) == ChaseShots.cut(
                                WarpShots.Angle.MOVIE, way, then, t - 0.05), when + ": a cut has its own number");
                        since = t;
                        cuts++;
                    }
                }
                assertTrue(cuts >= 3, way + " begun at " + began + " cuts " + cuts);
                assertEquals(ChaseShots.From.OUTSIDE, ChaseShots.from(way, ChaseShots.Viewer.coming(28 - began), 28));
            }
            assertEquals(ChaseShots.From.OUTSIDE, ChaseShots.from(way, ChaseShots.Viewer.CHASED, 0), way
                    + ": the chased as before");
        }
    }

    /** While her own ship is held she is near and in the picture; by Transwarp the tunnel's own camera has her. */
    @Test
    void herOwnShipIsNearInTheFirstShot() {
        double side = Math.toDegrees(Math.atan(0.47 * 16 / 9));
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (double began = 0; began <= 13.4; began += 0.6) {
                    for (double t = began; t < began + 4; t += 0.1) {
                        ChaseShots.Scene scene = chase.scene(t);
                        WarpShots.Shot s = ChaseShots.shot(WarpShots.Angle.MOVIE, scene,
                                ChaseShots.Viewer.coming(t - began), t);
                        String when = way + " cast " + cast + " begun at " + began + ", at " + t;
                        if (way == Warp.Kind.TRANSWARP) {
                            assertTrue(s == null || t >= ChaseRoad.RIP + 0.6, when);
                            continue;
                        }
                        ChaseShots.Seen own = scene.first();
                        double[] bow = new double[3];
                        double far = 0;
                        for (int a = 0; a < 3; a++) {
                            bow[a] = own.at()[a] + own.tan()[a] * own.size()[2] * 0.5;
                            far += Math.pow(s.eye()[a] - own.at()[a], 2);
                        }
                        assertTrue(off(s, bow) < side, when + ": " + off(s, bow));
                        assertTrue(Math.sqrt(far) < 2 * chase.stage().longest(), when + ": " + Math.sqrt(far));
                    }
                }
            }
        }
    }

    /** However big the chased ship is, whoever looks back from her sees who is after them. */
    @Test
    void fromTheChasedShipSheIsAlwaysSeen() {
        double side = Math.toDegrees(Math.atan(0.47 * 16 / 9));
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (double t = 0; t < ChaseRoad.END; t += 0.1) {
                    boolean wall = way == Warp.Kind.TRANSWARP && t < ChaseRoad.RIP + 1.8;
                    if (!wall && ChaseShots.aboardHer(WarpShots.Angle.MOVIE, way, ChaseShots.Viewer.CHASED, t)) {
                        WarpShots.Shot s = ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t),
                                ChaseShots.Viewer.CHASED, t);
                        double off = off(s, chase.scene(t).first().at());
                        assertTrue(off < side, way + " cast " + cast + " at " + t + ": " + off);
                    }
                }
            }
        }
    }

    @Test
    void theEyeIsNeverInsideAHull() {
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int which = 0; which < MovieChase.casts() * 2; which++) {
                int cast = which / 2;
                boolean chaser = which % 2 == 1;
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (WarpShots.Angle angle : WarpShots.Angle.values()) {
                    for (double t = 0; t < ChaseRoad.END; t += 0.1) {
                        ChaseShots.Scene scene = chase.scene(t);
                        WarpShots.Shot s = ChaseShots.shot(angle, scene, chaser ? ChaseShots.Viewer.coming(t)
                                : ChaseShots.Viewer.CHASED, t);
                        if (s == null) {
                            continue;
                        }
                        String when = way + " cast " + cast + " " + angle + " at " + t;
                        for (double x : s.eye()) {
                            assertTrue(Double.isFinite(x), when);
                        }
                        double[] h = chase.stage().host();
                        assertFalse(in(s.eye(), new double[3], h), when + ": inside the chased ship");
                        for (ChaseShots.Seen o : scene.ships()) {
                            // Until they are through, those who come by Transwarp are behind her tunnel's wall.
                            assertFalse((way != Warp.Kind.TRANSWARP || t > ChaseRoad.RIP) && in(s.eye(), o.at(),
                                    o.size()), when + ": inside one who comes");
                        }
                    }
                }
            }
        }
    }

    private static boolean in(double[] eye, double[] at, double[] size) {
        return Math.abs(eye[0] - at[0]) < size[0] / 2 && Math.abs(eye[1] - at[1]) < size[1] / 2
                && Math.abs(eye[2] - at[2]) < size[2] / 2;
    }

    @Test
    void whileTheSecondTunnelComesBothAreSeen() {
        // Four by three, sixteen by nine, and very wide.
        for (double aspect : new double[] {4 / 3.0, 16 / 9.0, 2.4}) {
            bothSeen(aspect);
        }
    }

    private static void bothSeen(double aspect) {
        double side = Math.toDegrees(Math.atan(0.42 * aspect));
        for (int cast = 0; cast < MovieChase.casts(); cast++) {
            MovieChase.Chase chase = MovieChase.chase(Warp.Kind.TRANSWARP, cast);
            for (double t = 4.7; t < 11.3; t += 0.2) {
                assertTrue(ChaseShots.outside(WarpShots.Angle.MOVIE, Warp.Kind.TRANSWARP,
                        ChaseShots.Viewer.CHASED, t), "outside at " + t);
                WarpShots.Shot s = ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t).in(aspect),
                        ChaseShots.Viewer.CHASED, t);
                double[] hole = chase.roads().get(0).hole();
                double[] away = chase.roads().get(0).away();
                double head = ChaseRoad.head(t) * chase.stage().length();
                double[] front = {hole[0] + away[0] * head, hole[1] + away[1] * head, hole[2] + away[2] * head};
                assertTrue(off(s, hole) < side,
                        "cast " + cast + " at " + t + ": where it will come in, " + off(s, hole));
                assertTrue(off(s, front) < side, "cast " + cast + " at " + t + ": its head, " + off(s, front));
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
        return ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(t),
                                ChaseShots.Viewer.CHASED, t).eye();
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

    /** The camera is hers for as long as {@link BreachFilm#last} keeps the film, and is given back with it. */
    @Test
    void itIsWatchedAsLongAsTheFilmRuns() {
        for (Warp.Kind way : Warp.Kind.values()) {
            MovieChase.Chase chase = MovieChase.chase(way, 0);
            double last = chase.roads().get(0).clock(BreachFilm.last(way));
            assertNotNull(ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(last - 0.1),
                    ChaseShots.Viewer.CHASED, last - 0.1), way + "");
            assertNull(ChaseShots.shot(WarpShots.Angle.MOVIE, chase.scene(last + 0.1),
                    ChaseShots.Viewer.CHASED, last + 0.1), way + "");
        }
    }
}
