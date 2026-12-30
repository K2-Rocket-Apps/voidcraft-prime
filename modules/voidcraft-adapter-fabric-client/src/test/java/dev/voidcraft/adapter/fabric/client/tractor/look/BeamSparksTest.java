package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Kind;
import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterSparks.Sprite;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The film's lights at the two ends of a beam (tb-film.js, tb-modes.js), at the film's own size: 1.9 m and 7.6 m. */
class BeamSparksTest {

    private static final Vector3d FROM = new Vector3d(0.0, 0.0, 0.0);
    private static final Vector3d TO = new Vector3d(0.0, 0.0, 40.0);
    private static final BeamFilm.Width FILM = new BeamFilm.Width(1.9, 7.6);

    private static BeamSparks at(TractorMode mode, double age, double ended, boolean snapped) {
        return BeamSparks.of(FROM, TO, FILM, mode, age, ended, snapped, 0.0, 5.0, false);
    }

    private static BeamSparks held(double age) {
        return at(TractorMode.HOLD, age, -1.0, false);
    }

    private static List<Sprite> near(BeamSparks sparks, Kind kind, double z) {
        return sparks.sprites().stream().filter(s -> s.kind() == kind && Math.abs(s.at().z - z) < 1.5).toList();
    }

    private static long streaks(BeamSparks sparks) {
        return sparks.sprites().stream().filter(s -> s.kind() == Kind.STREAK).count();
    }

    @Test
    void itFiresWithAFlashAndTwoRingsRoundTheBeam() {
        BeamSparks sparks = held(0.1);
        Sprite ring = near(sparks, Kind.RING, 0.0).get(0);
        assertEquals(2.0 + 0.1 * 40.0, ring.size(), 1e-9);
        assertEquals(1.6 * Math.exp(-0.3), ring.strength(), 1e-9);
        assertEquals(new Vector3d(0.0, 0.0, 1.0), ring.facing());
        assertEquals(3.0 + 0.1 * 50.0, near(sparks, Kind.WAVE, 0.0).get(0).size(), 1e-9);
        assertEquals(2, near(sparks, Kind.FLARE, 0.0).size());
        assertTrue(near(sparks, Kind.GLOW, 40.0).isEmpty(), "it has not landed yet");
        assertTrue(near(held(1.3), Kind.RING, 0.0).isEmpty());
    }

    @Test
    void itLandsWithAFlashARingAndSparksOffHerHull() {
        assertEquals(0, streaks(held(0.41)));
        BeamSparks sparks = held(0.62);
        assertEquals(18, streaks(sparks));
        assertEquals(4.0 + 2.0, near(sparks, Kind.GLOW, 40.0).stream().mapToDouble(Sprite::size).max().orElse(0.0),
                1e-9);
        assertEquals(1.0 + 0.2 * 24.0, near(sparks, Kind.RING, 40.0).get(0).size(), 1e-9);
        assertEquals(2.0 + 0.2 * 38.0, near(sparks, Kind.WAVE, 40.0).get(0).size(), 1e-9);
        for (Sprite s : sparks.sprites()) {
            if (s.kind() == Kind.STREAK) {
                assertTrue(s.to().z < 40.0, "sparks fly back off the hull, not into it");
            }
        }
        assertEquals(0, streaks(held(2.7)));
    }

    @Test
    void whileItHoldsBothItsEndsStayLit() {
        BeamSparks sparks = held(9.0);
        assertEquals(1, near(sparks, Kind.GLOW, 0.0).size());
        assertEquals(1, near(sparks, Kind.GLOW, 40.0).size());
        assertEquals(0, near(sparks, Kind.RING, 0.0).size() + near(sparks, Kind.RING, 40.0).size());
    }

    /** The seams of the held hull light up, and a front of light runs out over her at 26 m/s, 46 m at the most. */
    @Test
    void aWaveOfLightRunsOutOverTheHeldHull() {
        assertTrue(held(0.42).shines().stream().noneMatch(s -> s.grip() != null));
        assertEquals(26.0, grip(held(1.42)).front(), 1e-9);
        assertEquals(1.0 + 0.6 * Math.exp(-1.8), grip(held(1.42)).power(), 1e-9);
        assertEquals(46.0, grip(held(9.0)).front(), 1e-9);
        assertEquals(1.0, grip(held(1.42)).wave(), 1e-9);
        assertEquals(0.0, grip(held(9.0)).wave(), 1e-9, "a hull longer than that is not left with a ring round her");
        assertEquals(1.0, grip(held(9.0)).power(), 1e-4);
        assertEquals(0.5, grip(at(TractorMode.HOLD, 9.0, 0.55, false)).power(), 1e-4);
        assertTrue(at(TractorMode.HOLD, 9.0, 0.5, true).shines().stream().noneMatch(s -> s.grip() != null));
    }

    private static BeamSparks.Grip grip(BeamSparks sparks) {
        List<BeamSparks.Grip> grips = sparks.shines().stream().map(BeamSparks.Shine::grip)
                .filter(java.util.Objects::nonNull).toList();
        assertEquals(1, grips.size());
        assertNotNull(grips.get(0));
        return grips.get(0);
    }

    @Test
    void aPushSendsRingsOutAndNoOtherModeDoes() {
        for (TractorMode mode : TractorMode.values()) {
            long rings = at(mode, 9.0, -1.0, false).sprites().stream().filter(s -> s.kind() == Kind.RING).count();
            assertEquals(mode == TractorMode.PUSH ? 2 : 0, rings, mode.name());
        }
        double before = furthest(5.0);
        assertTrue(furthest(5.1) > before, "they run away from the emitter");
    }

    private static double furthest(double t) {
        return BeamSparks.of(FROM, TO, FILM, TractorMode.PUSH, 9.0, -1.0, false, 0.0, t, false).sprites().stream()
                .filter(s -> s.kind() == Kind.RING).mapToDouble(s -> s.at().z).max().orElseThrow();
    }

    @Test
    void tornItBurstsInTheMiddle() {
        BeamSparks sparks = at(TractorMode.HOLD, 9.0, 0.2, true);
        assertEquals(40, streaks(sparks));
        assertEquals(3.0 + 0.2 * 70.0, near(sparks, Kind.WAVE, 20.0).get(0).size(), 1e-9);
        assertEquals(6.0 + 0.2 * 24.0, near(sparks, Kind.GLOW, 20.0).get(0).size(), 1e-9);
        assertEquals(1, near(sparks, Kind.FLARE, 20.0).size());
        assertTrue(sparks.shines().stream().anyMatch(s -> s.reach() == 30.0 && Math.abs(s.from().z - 20.0) < 1e-9));
        assertTrue(at(TractorMode.HOLD, 9.0, BeamSparks.LASTS, true).sprites().isEmpty());
    }

    @Test
    void letGoItEndsWhereItIsLetGo() {
        assertEquals(2.0 + 0.2 * 30.0, near(at(TractorMode.TOW, 9.0, 0.2, false), Kind.WAVE, 0.0).get(0).size(),
                1e-9);
        BeamSparks pushed = at(TractorMode.PUSH, 9.0, 0.2, false);
        assertEquals(3.0 + 0.2 * 40.0, near(pushed, Kind.WAVE, 40.0).get(0).size(), 1e-9);
        assertTrue(near(pushed, Kind.WAVE, 0.0).isEmpty());
    }

    @Test
    void aSmallerBeamHasSmallerLights() {
        BeamSparks half = BeamSparks.of(FROM, TO, new BeamFilm.Width(0.95, 3.8), TractorMode.HOLD, 0.1, -1.0, false,
                0.0, 5.0, false);
        assertEquals((2.0 + 0.1 * 40.0) / 2.0, near(half, Kind.RING, 0.0).get(0).size(), 1e-9);
    }

    /** For a viewer who asked for calm: no burst of sparks, no lens flare, no flicker, and a third of the flash. */
    @Test
    void calmHasNoFlashes() {
        for (double[] when : new double[][] {{0.1, -1.0, 0.0}, {0.62, -1.0, 0.0}, {9.0, 0.05, 1.0}}) {
            BeamSparks calm = BeamSparks.of(FROM, TO, FILM, TractorMode.HOLD, when[0], when[1], when[2] > 0.0, 0.5,
                    5.0, true);
            for (Sprite s : calm.sprites()) {
                assertTrue(s.kind() != Kind.STREAK && s.kind() != Kind.FLARE, s.toString());
                assertTrue(s.strength() <= 0.95, s.toString());
            }
        }
    }

    @Test
    void nothingIsEverWithoutAPlaceOrASize() {
        for (TractorMode mode : TractorMode.values()) {
            for (double age = 0.0; age < 4.0; age += 0.07) {
                for (int end = 0; end < 3; end++) {
                    BeamSparks sparks = end == 0 ? held(age) : at(mode, 9.0, age, end == 1);
                    for (Sprite s : sparks.sprites()) {
                        assertTrue(s.at().isFinite() && s.size() > 0.0 && s.strength() >= 0.0, s.toString());
                    }
                    for (BeamSparks.Shine s : sparks.shines()) {
                        assertTrue(s.from().isFinite() && s.to().isFinite() && s.reach() > 0.0
                                && s.strength() >= 0.0, s.toString());
                    }
                }
            }
        }
    }
}
