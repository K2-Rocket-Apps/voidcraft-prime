package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.space.HullBox;
import java.util.List;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Dust drifts past a ship, never through her rooms, and hardly shows until something moves (ADR-0126 D7). */
class SpaceMotesIndoorsTest {

    private static final double X = 1_000.5;
    private static final double Y = 64.0;
    private static final double Z = -200.25;

    /** A 20 m hangar round the camera, in a frame of its own. */
    private static final HullBox HANGAR = new HullBox(new Matrix4d().translate(-X + 10, -Y + 10, -Z + 10),
            0, 0, 0, 20, 20, 20);

    @Test
    @DisplayName("standing in a 20 m hangar, no mote or streak is drawn in it, at rest or at 100 m/s")
    void noneInsideAHull() {
        for (double speed : new double[] {0, 100}) {
            List<SpaceMotes.Mote> field = SpaceMotes.around(X, Y, Z, speed, 0, 0, false);
            assertTrue(field.stream().anyMatch(SpaceMotesIndoorsTest::inTheHangar),
                    "the field itself has motes in the hangar at " + speed + " m/s, or this tests nothing");
            List<SpaceMotes.Mote> drawn = SpaceMotes.outdoors(field, X, Y, Z, HANGAR::crosses);
            assertFalse(drawn.stream().anyMatch(SpaceMotesIndoorsTest::inTheHangar),
                    "motes are drawn inside the hangar at " + speed + " m/s");
            assertFalse(drawn.isEmpty(), "the dust outside her is still drawn at " + speed + " m/s");
        }
    }

    @Test
    @DisplayName("nor in a room built of the world's own blocks: under a roof is indoors, over it is not")
    void noneUnderARoof() {
        // A roof over x 10 to 13 whose top is y 70; open sky everywhere else.
        SpaceMotes.Indoors rooms = SpaceMotes.underRoofs((x, z) -> x >= 10 && x <= 13 ? 70 : -384);
        assertTrue(rooms.covers(11.5, 64, 3, 11.5, 64, 3), "a dot under the roof");
        assertFalse(rooms.covers(11.5, 70.5, 3, 11.5, 70.5, 3), "a dot on top of it");
        assertFalse(rooms.covers(9.9, 64, 3, 9.9, 64, 3), "a dot beside the room");
        assertTrue(rooms.covers(9, 64, 3, 11, 64, 3), "a streak that ends in the room");
        assertTrue(rooms.covers(9, 64, 3, 14.9, 64, 3), "a streak right through it");
        assertFalse(rooms.covers(-2, 64, 3, 3.9, 64, 3), "a streak that never reaches it");
    }

    @Test
    @DisplayName("with no hull and no roof about, the field is untouched")
    void openSpaceIsUnchanged() {
        List<SpaceMotes.Mote> field = SpaceMotes.around(X, Y, Z, 30, 0, 0, false);
        assertEquals(field, SpaceMotes.outdoors(field, X, Y, Z, (ax, ay, az, bx, by, bz) -> false));
    }

    @Test
    @DisplayName("faint at rest and at walking pace, full at flying speed")
    void faintAtRest() {
        double atRest = brightest(0);
        double walking = brightest(4.3);
        double flying = brightest(20);
        assertTrue(atRest > 0.05, "still there to be moved past: " + atRest);
        assertTrue(atRest <= 0.4 * flying, "at rest " + atRest + " against " + flying + " in flight");
        assertTrue(walking <= 0.5 * flying, "walking " + walking + " against " + flying + " in flight");
        assertEquals(flying, brightest(400), 1.0e-6, "no brighter however fast she goes");
        assertEquals(SpaceMotes.around(X, Y, Z, 0, 0, 0, false).size(),
                SpaceMotes.around(X, Y, Z, 20, 0, 0, false).size(), "the same motes, only fainter");
    }

    private static double brightest(double speed) {
        return SpaceMotes.around(X, Y, Z, 0, 0, speed, false).stream().mapToDouble(SpaceMotes.Mote::alpha).max()
                .orElseThrow();
    }

    /** Whether any point of the streak, sampled every few centimetres, is in the hangar. */
    private static boolean inTheHangar(SpaceMotes.Mote mote) {
        for (int step = 0; step <= 100; step++) {
            double t = step / 100.0;
            if (Math.abs(mote.x() - mote.sx() * t) < 9.99 && Math.abs(mote.y() - mote.sy() * t) < 9.99
                    && Math.abs(mote.z() - mote.sz() * t) < 9.99) {
                return true;
            }
        }
        return false;
    }
}
