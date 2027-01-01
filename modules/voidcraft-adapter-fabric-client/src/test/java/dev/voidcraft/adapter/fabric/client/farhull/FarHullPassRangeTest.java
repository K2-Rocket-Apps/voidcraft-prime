package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A far hull is drawn whole at every distance. The live run of 1 January 2027 had a Tempest 1,000 m off with a view
 * 1,024 m deep: only the near ends of her engines were drawn.
 */
@DisplayName("a far hull across the end of the view")
class FarHullPassRangeTest {

    private static final double VIEW = 1_024;
    private static final double RADIUS = 145;

    /** The game's own view: 70 degrees up and down, on a wide screen. */
    private static final Matrix4f PICTURE = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.05f,
            (float) VIEW);

    /**
     * Whether the point this far off is inside what one of the two ranges draws.
     *
     * @param slant how deep along the view's axis a metre straight out goes there: 1 in the middle of the picture
     */
    private static boolean shown(double point, double distance, double slant) {
        double nearest = distance - RADIUS;
        double farthest = distance + RADIUS;
        boolean inView = FarHullPass.drawnIn(nearest, farthest, VIEW, false) && point * slant <= VIEW;
        float[] range = FarHullPass.depthRange(FarHullPass.start(nearest, VIEW, true), farthest,
                FarHullPass.corner(PICTURE));
        boolean past = FarHullPass.drawnIn(nearest, farthest, VIEW, true) && point * slant >= range[0]
                && point * slant <= range[1];
        return inView || past;
    }

    @Test
    @DisplayName("has every part of her drawn, at every distance on the way out and everywhere in the picture")
    void everyPartIsDrawnAtEveryDistance() {
        for (double slant : new double[] {1, 0.9, 0.8, 0.7, 0.6, FarHullPass.corner(PICTURE)}) {
            for (double distance = 300; distance <= 3_000; distance += 5) {
                for (double part = -RADIUS; part <= RADIUS; part += 5) {
                    assertTrue(shown(distance + part, distance, slant), "the part " + (distance + part)
                            + " m off of a hull " + distance + " m off, " + slant + " from the middle");
                }
            }
        }
    }

    @Test
    @DisplayName("a corner of the picture looks this far from its axis")
    void theCorner() {
        double up = Math.tan(Math.toRadians(35));
        double across = up * 16 / 9;
        assertEquals(1 / Math.sqrt(1 + up * up + across * across), FarHullPass.corner(PICTURE), 1e-6);
    }

    @Test
    @DisplayName("is drawn twice only while she lies across it")
    void twiceOnlyAcross() {
        assertFalse(FarHullPass.drawnIn(555, 845, VIEW, true));
        assertTrue(FarHullPass.drawnIn(555, 845, VIEW, false));
        assertTrue(FarHullPass.drawnIn(855, 1_145, VIEW, true));
        assertTrue(FarHullPass.drawnIn(855, 1_145, VIEW, false));
        assertTrue(FarHullPass.drawnIn(1_355, 1_645, VIEW, true));
        assertFalse(FarHullPass.drawnIn(1_355, 1_645, VIEW, false));
    }

    @Test
    @DisplayName("is in the view alone when she ends right at its end")
    void endingAtItsEnd() {
        assertFalse(FarHullPass.drawnIn(VIEW - 290, VIEW, VIEW, true));
    }
}
