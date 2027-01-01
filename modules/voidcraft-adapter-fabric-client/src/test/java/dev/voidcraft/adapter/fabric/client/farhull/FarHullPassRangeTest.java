package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** Whether the point this far off is inside what one of the two ranges draws. */
    private static boolean shown(double point, double distance) {
        double nearest = distance - RADIUS;
        double farthest = distance + RADIUS;
        boolean inView = FarHullPass.drawnIn(nearest, farthest, VIEW, false) && point <= VIEW;
        float[] range = FarHullPass.depthRange(Math.max(nearest, 0.95 * VIEW), farthest);
        boolean past = FarHullPass.drawnIn(nearest, farthest, VIEW, true) && point >= range[0] && point <= range[1];
        return inView || past;
    }

    @Test
    @DisplayName("has every part of her drawn, at every distance on the way out")
    void everyPartIsDrawnAtEveryDistance() {
        for (double distance = 300; distance <= 3_000; distance += 5) {
            for (double part = -RADIUS; part <= RADIUS; part += 5) {
                assertTrue(shown(distance + part, distance), "the part " + (distance + part) + " m off of a hull "
                        + distance + " m off");
            }
        }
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
