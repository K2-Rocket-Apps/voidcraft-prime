package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

class FaceClipTest {

    @Test
    void aSlidingBowOnlyDentsThePlateItStillCoversWhenItArrives() {
        var table = LabTables.named(LabTables.TODAY);
        for (int sign : List.of(1, -1)) {
            var region = new EngineRegion(RegionConfig.STANDARD, table, GroundSource.space(), List.of());
            var bow = LabHull.box("bow", LabTables.block("voidcraft:capital_armor"), 1, 1, 10);
            var plate = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 2, 1, 10);
            // Travel 1 cm along both axes. The bow leaves the seam at 90% of the step
            // and arrives at the plate at 98%, so only one of its two cells can be hit.
            double x = sign > 0 ? 0.991 : 0.009;
            var start = BodyMotion.still(new WorldPoint(x, 0, -10.0098), Rotation.IDENTITY);
            region.add(BodyStart.hull(new BodyId(1), bow.with(table),
                    start.moving(new WorldVector(0.6 * sign, 0, 0.6))));
            region.add(BodyStart.hull(new BodyId(2), plate.with(table),
                    BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
            var result = region.step(StepInput.NONE);
            var dents = result.changes().stream().filter(Change.CellDamaged.class::isInstance)
                    .map(Change.CellDamaged.class::cast).map(Change.CellDamaged::cell).toList();
            assertEquals(List.of(new BlockCell(sign > 0 ? 1 : 0, 0, 0)), dents);
        }
    }

    @Test
    void aSlidingStripOnlyPushesBetweenItsArrivalAndExit() {
        FaceClip face = new FaceClip();
        face.start();
        face.corner(0.4375, -0.5, 0.0625);
        face.corner(1.4375, -0.5, 0.0625);
        face.corner(1.4375, 0.5, 0.0625);
        face.corner(0.4375, 0.5, 0.0625);
        face.motion(0.125, 0, 0.125, 0, 0, 0);
        // The strip reaches z = 0 at t = 1/4. Its width falls linearly from 1/8 to zero at t = 3/4.
        assertTrue(face.moving(new double[] {-0.5, -0.5, 0}, new double[] {0.5, 0.5, 1},
                2, 1, 0.125, new double[3]));
        assertEquals(0.25, face.enters, 1e-12);
        assertEquals(0.125, face.area, 1e-12);
        assertEquals(1.0 / 32, face.effective, 1e-12);
        assertEquals(5.0 / 12, face.mean, 1e-12);
    }

    @Test
    void aPlateCornerCrossesTheMiddleOfAnEdgeWithoutAnyVertexChangingSides() {
        // A diamond slides over the corner of a square plate. At the end of the pass the
        // intersection is a right triangle. Its legs grow at 0.1 blocks per step.
        double leg = Math.sqrt(0.5) + 1.0 - 1.065 - 0.6;
        double duration = leg / 0.1;
        double peak = 0.5 * leg * leg;
        for (int sign : List.of(1, -1)) {
            FaceClip clip = cornerPass(sign, 0, 1);
            assertEquals(peak, clip.area, 1e-12);
            assertEquals(peak * duration / 3, clip.effective, 1e-12);
            assertEquals(sign > 0 ? 1 - duration : 0, clip.enters, 1e-12);
            assertEquals(sign > 0 ? 1 - duration / 4 : duration / 4, clip.mean, 1e-12);
            FaceClip part = sign > 0 ? cornerPass(sign, 0.5, 1) : cornerPass(sign, 0, 0.5);
            assertEquals(clip.effective, part.effective / 2, 1e-12);
        }
    }

    private static FaceClip cornerPass(int sign, double from, double to) {
        var clip = new FaceClip();
        clip.start();
        double mid = sign * (0.5 * (from + to) - 0.5);
        double x = 1.115 - 0.1 * mid;
        double z = 0.49 - 0.01 * mid;
        double r = Math.sqrt(0.5);
        clip.corner(x - r, 0.6, z);
        clip.corner(x, 0.6 - r, z);
        clip.corner(x + r, 0.6, z);
        clip.corner(x, 0.6 + r, z);
        double length = sign * (to - from);
        clip.motion(-0.05 * length, 0, -0.005 * length, 0, 0, 0);
        assertTrue(clip.moving(new double[] {-0.5, -0.5, -0.5}, new double[] {0.5, 0.5, 0.5},
                2, -1, 0.005 * length, new double[3]));
        return clip;
    }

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
