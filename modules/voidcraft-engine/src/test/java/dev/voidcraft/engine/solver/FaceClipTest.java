package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FaceClipTest {

    private static FaceClip crossing(double depth, double tilt, double way, double spin) {
        FaceClip face = new FaceClip();
        face.start();
        face.corner(-0.5, -0.5, depth - 0.5 * tilt);
        face.corner(0.5, -0.5, depth + 0.5 * tilt);
        face.corner(0.5, 0.5, depth + 0.5 * tilt);
        face.corner(-0.5, 0.5, depth - 0.5 * tilt);
        assertTrue(face.sweep(new double[] {-0.5, -0.5, 0}, new double[] {0.5, 0.5, 1},
                2, 1, way, new double[] {spin, 0, 0}));
        return face;
    }

    @Test
    void theCentroidOfTheBiteBelongsToItsWidestFootprint() {
        FaceClip face = crossing(0, 0.01, 0.005, 0);
        // The right edge pushes longer. At full width the whole face is caught.
        assertEquals(1.0 / 6, face.x, 1e-9);
        assertEquals(0, face.biteX, 1e-9);
        assertEquals(0, face.biteY, 1e-9);
        assertEquals(0, face.biteZ, 1e-9);
        FaceClip strip = crossing(-0.004875, 0.01, 0.000125, 0);
        assertEquals(0.4875, strip.biteX, 1e-9);
        assertEquals(0, strip.biteY, 1e-9);
        assertEquals(0, strip.biteZ, 1e-9);
    }

    @Test
    void theTwistOfANarrowStripDependsOnBothItsDimensions() {
        FaceClip face = new FaceClip();
        face.start();
        face.corner(-0.5, -0.5, 0.2);
        face.corner(0.5, -0.5, 0.2);
        face.corner(0.5, 0.5, 0.2);
        face.corner(-0.5, 0.5, 0.2);
        assertTrue(face.sweep(new double[] {-0.5, 0.46, 0}, new double[] {0.5, 1.46, 1},
                2, 1, 0, new double[3]));
        face.moments(new double[] {1, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 1);
        assertEquals(0.04, face.area, 1e-12);
        assertEquals(1.0 / 12, face.uu, 1e-12);
        assertEquals(0.04 * 0.04 / 12, face.vv, 1e-12);
        assertEquals(0, face.uv, 1e-12);
    }

    @Test
    void theLeadingEdgePushesLongerAndTurnsTheBlock() {
        // The right edge enters at time 0, the left at time 1. At time t a strip
        // of width t pushes at x = (1 - t) / 2. Integrate both moments over time.
        FaceClip face = crossing(0, 0.01, 0.005, 0);
        assertEquals(0.5 * Math.hypot(1, 0.01), face.effective, 1e-9);
        assertEquals(1.0 / 6, face.x, 1e-9);
        assertEquals(2.0 / 3, face.mean, 1e-9);
    }

    @Test
    void theGrippedAreaIncludesTheLastCornerToEnter() {
        FaceClip face = crossing(0, 0.01, 0.005, 0);
        assertEquals(Math.hypot(1, 0.01), face.area, 1e-9);
        FaceClip strip = crossing(-0.004875, 0.01, 0.000125, 0);
        assertEquals(0.025 * Math.hypot(1, 0.01), strip.area, 1e-9);
    }

    @Test
    void aRecedingFaceLeavesPartwayThroughEvenWithNegligibleSpin() {
        for (double spin : new double[] {0, 1e-14}) {
            FaceClip face = crossing(0.001, 0, -0.0025, spin);
            assertEquals(0.7, face.effective, 1e-9);
            assertEquals(0.35, face.mean, 1e-9);
        }
    }
}
