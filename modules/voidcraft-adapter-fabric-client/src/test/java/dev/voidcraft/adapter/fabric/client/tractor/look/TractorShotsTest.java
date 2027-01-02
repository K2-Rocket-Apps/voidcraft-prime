package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The three films' own cameras (tb-film.js, tb-modes.js), in the films' own scene and in others. */
class TractorShotsTest {

    /** The Cosco, whose middle is the films' 0, 0, 0, and the Strake 47 m off her bow. */
    private static final Vector3d COSCO = new Vector3d();
    private static final Vector3d E1 = new Vector3d(-31.5, 42.5, 255.2);
    private static final Vector3d E2 = new Vector3d(32.5, 42.5, 254.2);
    private static final Vector3d STRAKE = new Vector3d(-10.0, 41.5, 346.0);
    private static final Vector3d GRIP = new Vector3d(-9.0, 41.0, 302.0);
    private static final Vector3d X = new Vector3d(1.0, 0.0, 0.0);
    private static final Vector3d Y = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3d Z = new Vector3d(0.0, 0.0, 1.0);

    private static TractorShots.Scene film() {
        return new TractorShots.Scene(E1, E2, GRIP, STRAKE, 100.0, Z, COSCO, 523.0, X, Y, Z, 4.0, null, null);
    }

    private static void near(double x, double y, double z, Vector3d found) {
        assertEquals(x, found.x, 0.6, () -> found.toString());
        assertEquals(y, found.y, 0.6, () -> found.toString());
        assertEquals(z, found.z, 0.6, () -> found.toString());
    }

    /** The console's small picture can only be taken near its player, who may sit 200 m from the emitter. */
    @Test
    void aShotTooFarOffIsTakenFromTheNearestViewThatCanBe() {
        Vector3d player = new Vector3d(0.0, 60.0, 100.0);
        for (double limit : new double[] {170.0, 190.0, 260.0}) {
            java.util.function.Predicate<TractorShots.View> shows = view -> view.eye().distance(player) < limit;
            TractorShots.Angle angle = TractorShots.nearer(film(), shows);
            assertEquals(TractorShots.Angle.EMITTER, angle, "by the emitter, " + limit);
            assertTrue(shows.test(TractorShots.view(angle, film())));
        }
        assertEquals(TractorShots.Angle.FILM, TractorShots.nearer(film(), view -> false), "none can be shown");
        TractorShots.View side = TractorShots.view(TractorShots.Angle.SIDE, film());
        assertEquals(TractorShots.Angle.SIDE, TractorShots.nearer(film(), view -> view.eye().equals(side.eye())));
    }

    private static java.util.function.Predicate<TractorShots.View> only(TractorShots.Angle... angles) {
        return view -> java.util.Arrays.stream(angles)
                .anyMatch(angle -> TractorShots.view(angle, film()).eye().equals(view.eye()));
    }

    @Test
    void aViewTakenInAShotsPlaceIsKeptWhileItCanBeShownAndNoLonger() {
        TractorShots.View shot = TractorShots.view(TractorShots.Shot.TOW, film(), 0.0);
        java.util.function.Predicate<TractorShots.View> sees = view -> true;
        assertEquals(TractorShots.Angle.FILM,
                TractorShots.instead(TractorShots.Angle.FILM, shot, film(), view -> true, sees), "the shot itself");
        assertEquals(TractorShots.Angle.SIDE, TractorShots.instead(TractorShots.Angle.SIDE, shot, film(),
                only(TractorShots.Angle.EMITTER, TractorShots.Angle.SIDE), sees), "kept, though another comes first");
        assertEquals(TractorShots.Angle.ABOVE, TractorShots.instead(TractorShots.Angle.SIDE, shot, film(),
                only(TractorShots.Angle.ABOVE), sees), "the ships drew apart and it went out of reach");
    }

    @Test
    void aFreeViewIsTakenBeforeOneWithAHullBeforeIt() {
        TractorShots.View shot = TractorShots.view(TractorShots.Shot.TOW, film(), 0.0);
        java.util.function.Predicate<TractorShots.View> shows =
                only(TractorShots.Angle.EMITTER, TractorShots.Angle.ABOVE);
        assertEquals(TractorShots.Angle.ABOVE, TractorShots.instead(TractorShots.Angle.FILM, shot, film(), shows,
                only(TractorShots.Angle.ABOVE, TractorShots.Angle.SIDE)));
        assertEquals(TractorShots.Angle.EMITTER, TractorShots.instead(TractorShots.Angle.FILM, shot, film(), shows,
                view -> false), "a wall is better than no picture");
    }

    @Test
    void itChargesCloseByTheEmitterAsTheFilmDoes() {
        TractorShots.View start = TractorShots.view(TractorShots.Shot.CHARGE, film(), 0.0);
        near(-31.5 + Math.sin(-0.85) * 30.0, 50.5, 255.2 + Math.cos(-0.85) * 30.0, start.eye());
        near(-26.5, 42.0, 262.2, start.at());
        assertEquals(40.0, start.fov(), 1e-9);
        assertEquals(0.04, start.roll(), 1e-9);
        TractorShots.View end = TractorShots.view(TractorShots.Shot.CHARGE, film(), 60.0);
        near(-31.5 + Math.sin(-0.55) * 20.0, 47.5, 255.2 + Math.cos(-0.55) * 20.0, end.eye());
        assertEquals(34.0, end.fov(), 1e-9);
    }

    @Test
    void theTowIsSeenFromAheadOfThemBoth() {
        TractorShots.View tow = TractorShots.view(TractorShots.Shot.TOW, film(), 0.0);
        near(-250.0, 95.0, 530.0, tow.eye());
        near(-10.0, 30.0, 285.0, tow.at());
    }

    @Test
    void everyShotLooksAtWhatItIsAboutFromOutsideHer() {
        for (TractorShots.Shot shot : TractorShots.Shot.values()) {
            for (double age : new double[] {0.0, 2.0, 30.0}) {
                TractorShots.View view = TractorShots.view(shot, film(), age);
                assertTrue(view.eye().isFinite() && view.at().isFinite(), shot.name());
                assertTrue(view.fov() >= 30.0 && view.fov() <= 60.0, shot.name());
                assertTrue(view.eye().distance(view.at()) > 5.0, shot.name());
                assertTrue(new Vector3d(view.eye()).sub(STRAKE).length() > 40.0, shot + " is inside her");
            }
        }
    }

    /** Whatever way round the ships lie in the world, and however large they are, the picture is the same. */
    @Test
    void thePictureTurnsAndGrowsWithTheShips() {
        for (TractorShots.Shot shot : TractorShots.Shot.values()) {
            TractorShots.View here = TractorShots.view(shot, film(), 1.7);
            TractorShots.Scene twice = new TractorShots.Scene(turned(E1), turned(E2), turned(GRIP), turned(STRAKE),
                    200.0, new Vector3d(X), turned(COSCO), 1046.0, new Vector3d(Z).negate(), Y, new Vector3d(X), 8.0,
                    null, null);
            TractorShots.View there = TractorShots.view(shot, twice, 1.7);
            Vector3d eye = turned(here.eye());
            assertEquals(eye.x, there.eye().x, 1e-6, shot.name());
            assertEquals(eye.y, there.eye().y, 1e-6, shot.name());
            assertEquals(eye.z, there.eye().z, 1e-6, shot.name());
        }
    }

    /** Twice as large, a quarter turn round, somewhere else. */
    private static Vector3d turned(Vector3d p) {
        return new Vector3d(p.z, p.y, -p.x).mul(2.0).add(900.0, 70.0, -40.0);
    }

    @Test
    void theOtherSideIsTheSamePictureTheOtherWayRound() {
        TractorShots.View view = TractorShots.view(TractorShots.Shot.FIRE, film(), 1.0);
        TractorShots.View other = TractorShots.view(TractorShots.Shot.FIRE, film().mirrored(), 1.0);
        Vector3d middle = new Vector3d(E1).lerp(GRIP, 0.5);
        assertTrue((view.eye().x - middle.x) * (other.eye().x - middle.x) < 0.0);
        assertEquals(view.eye().y, other.eye().y, 1e-6);
        assertEquals(-TractorShots.view(TractorShots.Shot.CHARGE, film(), 1.0).roll(),
                TractorShots.view(TractorShots.Shot.CHARGE, film().mirrored(), 1.0).roll(), 1e-12);
    }

    @Test
    void theSceneIsLaidAlongTheBeamAndNeverFallsOver() {
        for (Vector3d held : new Vector3d[] {new Vector3d(0.0, 0.0, 60.0), new Vector3d(0.0, 60.0, 0.0),
                new Vector3d(0.0, -60.0, 0.0), new Vector3d(30.0, -5.0, -20.0)}) {
            TractorShots.Scene scene = TractorShots.Scene.of(new Vector3d(), null, held, held, 40.0, Z, new Vector3d(),
                    100.0, Y, Z, 4.0);
            assertEquals(1.0, scene.ahead().length(), 1e-9);
            assertEquals(0.0, scene.ahead().dot(scene.up()), 1e-9);
            assertEquals(1.0, scene.side().dot(new Vector3d(scene.up()).cross(scene.ahead())), 1e-9);
            assertEquals(1.0, scene.ahead().dot(new Vector3d(held).normalize()), 1e-9);
        }
    }

    @Test
    void theHandShakesOnlyWhenSomethingPullsAndNeverForCalm() {
        TractorShots.View view = TractorShots.view(TractorShots.Shot.FIRE, film(), 1.0);
        assertEquals(view, TractorShots.shaken(view, 0.0, 5.0, false));
        TractorShots.View shaken = TractorShots.shaken(view, 1.6, 5.03, false);
        double off = shaken.at().distance(view.at());
        assertTrue(off > 0.05 && off < 0.04 * view.eye().distance(view.at()), "off by " + off);
        TractorShots.View calm = TractorShots.shaken(TractorShots.view(TractorShots.Shot.CHARGE, film(), 1.0), 1.6,
                5.03, true);
        assertEquals(0.0, calm.roll());
        assertEquals(TractorShots.view(TractorShots.Shot.CHARGE, film(), 1.0).at(), calm.at());
    }

    /** Two ships of a size are not the films' two: the last shot still has all of both, whoever is the larger. */
    @Test
    void theLastShotHasBothShipsInIt() {
        for (double[] size : new double[][] {{80.0, 80.0}, {30.0, 150.0}, {150.0, 30.0}}) {
            double off = 40.0;
            Vector3d held = new Vector3d(0.0, 0.0, off + size[0] / 2.0);
            TractorShots.Scene scene = TractorShots.Scene.of(new Vector3d(), null, new Vector3d(0.0, 0.0, off), held,
                    size[0], Z, new Vector3d(0.0, 0.0, -size[1] / 2.0), size[1], Y, Z, 4.0);
            TractorShots.View end = TractorShots.view(TractorShots.Shot.END, scene, 60.0);
            for (double z : new double[] {-size[1], off + size[0]}) {
                Vector3d way = new Vector3d(0.0, 0.0, z).sub(end.eye()).normalize();
                double aside = Math.toDegrees(way.angle(new Vector3d(end.at()).sub(end.eye()).normalize()));
                assertTrue(aside < 32.0, size[0] + " and " + size[1] + ": " + z + " is " + aside + " degrees off");
            }
        }
    }

    @Test
    void withNoBridgeKnownHerFightIsShownInstead() {
        for (double age : new double[] {0.0, 1.3, 4.0}) {
            for (TractorShots.Shot shot : List.of(TractorShots.Shot.BRIDGE, TractorShots.Shot.ALARM)) {
                assertEquals(TractorShots.view(TractorShots.Shot.SURGE, film(), age),
                        TractorShots.view(shot, film(), age));
            }
        }
    }

    @Test
    void theShotOfHerComingToRestStaysOnTheBeamHoweverSheTumbles() {
        Vector3d lead = new Vector3d(0, 0, 0);
        Vector3d held = new Vector3d(0, 0, 16);
        for (int turn = 0; turn < 360; turn += 5) {
            double a = Math.toRadians(turn);
            Vector3d bow = new Vector3d(0, Math.sin(a), Math.abs(Math.cos(a)));
            TractorShots.Scene scene = TractorShots.Scene.of(lead, null, new Vector3d(0, 0, 14), held, 7.0, bow,
                    new Vector3d(0, 0, -8), 16.0, new Vector3d(0, 1, 0), new Vector3d(0, 0, 1), 4.0);
            for (double age = 0.0; age <= 4.8; age += 0.6) {
                TractorShots.View view = TractorShots.view(TractorShots.Shot.DIES, scene, age);
                Vector3d way = new Vector3d(view.at()).sub(view.eye()).normalize();
                Vector3d aside = new Vector3d(way).cross(Y).normalize();
                Vector3d beam = new Vector3d(0, 0, 9).sub(view.eye());
                double across = Math.toDegrees(Math.atan2(beam.dot(aside), beam.dot(way)));
                double high = Math.toDegrees(Math.atan2(beam.dot(new Vector3d(aside).cross(way)), beam.dot(way)));
                assertTrue(Math.abs(high) < 0.4 * view.fov() && Math.abs(across) < 0.8 * view.fov(),
                        "turned " + turn + " after " + age + " s the beam is " + across + " aside, " + high + " up");
            }
        }
    }
}
