package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

final class CollisionSweepTest {
    private static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");
    private static final BlockRegion CELL = BlockRegion.of(new BlockCell(0, 0, 0));
    private static final double EPSILON = 2.0e-7;

    @Test
    void rotatingGlanceBoundsTheLastPossibleContactOnTheSeparatingAxis() {
        var a = motion(0, 0, 0, new WorldVector(.5, 2, 0), new WorldVector(0, 0, .01));
        var b = motion(1, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
        var hit = CollisionSweep.first(a, CELL, b, CELL);
        assertEquals(CollisionSweep.Status.HIT, hit.status());
        // The lower edge cannot clear before half a step minus the rotational displacement.
        // At .51 even the farthest corner has moved at least 1.02 - sqrt(3) * .01 > 1.
        assertTrue(hit.exitBound() > .49 && hit.exitBound() < .51);
        assertEquals(hit.exitBound(), CollisionSweep.first(b, CELL, a, CELL).exitBound(), EPSILON);
    }

    @Test
    void translatingGlanceClipsBothEndsOfTheContactWindow() {
        var a = motion(0, 0, 0, new WorldVector(1, 1.25, 0), WorldVector.ZERO);
        var b = motion(1.5, -.25, 0, WorldVector.ZERO, WorldVector.ZERO);
        var hit = CollisionSweep.first(a, CELL, b, CELL);
        assertEquals(CollisionSweep.Status.HIT, hit.status());
        assertEquals(.5, hit.fraction(), EPSILON);
        assertEquals(.6, hit.exitBound(), EPSILON);
    }

    @Test
    void translationAndNormalAreAccurateAtWorldScale() {
        for (double origin : new double[] {0, 40_000, 2_000_000, 29_999_000}) {
            var a = motion(origin, 0, origin, new WorldVector(5, 0, 0), WorldVector.ZERO);
            var b = motion(origin + 3, 0.25, origin, WorldVector.ZERO, WorldVector.ZERO);
            var hit = CollisionSweep.first(a, CELL, b, CELL);
            assertEquals(CollisionSweep.Status.HIT, hit.status());
            assertEquals(0.4, hit.fraction(), EPSILON);
            assertEquals(new WorldVector(-1, 0, 0), hit.normal());
            assertEquals(origin + 3, hit.point().x(), EPSILON);
            assertEquals(0.625, hit.point().y(), EPSILON);
            assertEquals(origin + 0.5, hit.point().z(), EPSILON);
            double error = hit.point().minus(new WorldPoint(origin + 3, 0.625, origin + 0.5)).length();
            double normalError = hit.normal().minus(new WorldVector(-1, 0, 0)).length();
            System.out.printf(java.util.Locale.ROOT, "SWEEP origin=%.0f positionError=%.9g normalError=%.9g%n",
                    origin, error, normalError);
        }
    }

    @Test
    void opposingBodiesUseRelativeMotion() {
        var hit = CollisionSweep.first(motion(0, 0, 0, new WorldVector(5, 0, 0), WorldVector.ZERO), CELL,
                motion(5, 0, 0, new WorldVector(-3, 0, 0), WorldVector.ZERO), CELL);
        assertEquals(CollisionSweep.Status.HIT, hit.status());
        assertEquals(0.5, hit.fraction(), EPSILON);
        assertEquals(3.5, hit.point().x(), EPSILON);
    }

    @Test
    void glancingPassAndInitialOverlapHaveDifferentDispositions() {
        var a = motion(0, 0, 0, new WorldVector(5, 0, 0), WorldVector.ZERO);
        var miss = motion(3, 1.00001, 0, WorldVector.ZERO, WorldVector.ZERO);
        var overlap = motion(0.75, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
        assertEquals(CollisionSweep.Status.MISS, CollisionSweep.first(a, CELL, miss, CELL).status());
        assertEquals(CollisionSweep.Status.OVERLAP, CollisionSweep.first(a, CELL, overlap, CELL).status());
    }

    @Test
    void adjacentTileTangenciesDoNotMultiplyTheFlatPlateManifold() {
        var a = motion(0, 1.25, 0, new WorldVector(0, -1, 0), WorldVector.ZERO);
        var b = motion(0, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
        int hits = 0;
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                var cell = BlockRegion.of(new BlockCell(x, 0, z));
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        var tile = BlockRegion.of(new BlockCell(x + dx, 0, z + dz));
                        if (CollisionSweep.first(a, cell, b, tile).status() == CollisionSweep.Status.HIT) {
                            hits++;
                        }
                    }
                }
            }
        }
        assertEquals(49, hits);
    }

    @Test
    void rotationSweepsRemoteCellAndFastSpinIsRefused() {
        var tip = BlockRegion.of(new BlockCell(9, 0, 0));
        var rotating = motion(0, 0, 0, WorldVector.ZERO, new WorldVector(0, 0, 0.10));
        var wall = motion(9, 1.5, 0, WorldVector.ZERO, WorldVector.ZERO);
        var hit = CollisionSweep.first(rotating, tip, wall, CELL);
        double expected = 0.05;
        for (int i = 0; i < 5; i++) {
            expected -= (10 * Math.sin(expected) + Math.cos(expected) - 1.5)
                    / (10 * Math.cos(expected) - Math.sin(expected));
        }
        assertEquals(CollisionSweep.Status.HIT, hit.status());
        assertEquals(expected / 0.10, hit.fraction(), 2.0e-6);
        assertEquals(-1, hit.normal().y(), EPSILON);
        assertEquals(1.5, hit.point().y(), EPSILON);
        assertTrue(rotating.bounds(tip).contains(DIMENSION, hit.point()));
        var fast = motion(0, 0, 0, WorldVector.ZERO, new WorldVector(0, 0, 0.13));
        assertEquals(CollisionSweep.Status.UNSUPPORTED, CollisionSweep.first(fast, tip, wall, CELL).status());
    }

    @Test
    void aLongHullFallingWithAHairOfSpinStillHits() {
        // Issue #651's live Strake drop: a keel cell 50 m from the centre of mass, falling 0.71 m a step, with the
        // spin a resting hull keeps (micro-radians a step). The rotating path must resolve it as the translating one.
        for (double spin : new double[] {0, 1.0e-9, 1.0e-7, 1.0e-5}) {
            for (double height : new double[] {0.3, 0.05, 0.7}) {
                var frame = new ShipFrame(DIMENSION, ModelPoint.ORIGIN, new WorldPoint(0, 1 + height, 0),
                        Rotation.IDENTITY, 1);
                var a = new CollisionSweep.Motion(frame, new ModelPoint(0.5, 4.0, 50.5), new WorldVector(0, -0.71, 0),
                        new WorldVector(spin, spin * 0.3, spin * 0.1));
                var ground = motion(0, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
                var hit = CollisionSweep.first(a, CELL, ground, CELL);
                assertEquals(CollisionSweep.Status.HIT, hit.status(), "spin " + spin + " height " + height);
                assertEquals(height / 0.71, hit.fraction(), 0.02, "spin " + spin + " height " + height);
            }
        }
    }

    @Test
    void pitchingKeelHitsThePadWithoutExhaustingAdvancesOnTheAdjacentSeam() {
        var falling = new CollisionSweep.Motion(motion(0, 1.5, 0, WorldVector.ZERO, WorldVector.ZERO).start(),
                new ModelPoint(0.5, 4, 50.5), new WorldVector(0, -1.3, 0), new WorldVector(0.0013, 0, 0));
        var below = motion(0, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
        var adjacent = motion(1.00001, 0, 0, WorldVector.ZERO, WorldVector.ZERO);
        assertEquals(CollisionSweep.Status.HIT, CollisionSweep.first(falling, CELL, below, CELL).status());
        assertEquals(CollisionSweep.Status.MISS, CollisionSweep.first(falling, CELL, adjacent, CELL).status());
    }

    @Test
    void repeatedCellSweepsAgreeExactlyWithIndependentRegions() {
        for (double angle : new double[] {0, 1e-6, 0.03, 0.13}) {
            var moving = motion(3, 1, -4, new WorldVector(-3, -1, 4), new WorldVector(angle, 0, 0));
            var frame = new ShipFrame(DIMENSION, ModelPoint.ORIGIN, new WorldPoint(0.5, 0, 0),
                    Rotation.ofAxisAngle(1, 2, 3, 0.5), 1);
            var target = new CollisionSweep.Motion(frame, ModelPoint.ORIGIN, WorldVector.ZERO,
                    new WorldVector(0, angle * 0.3, 0));
            var pair = new CollisionSweep.CellPair(moving, target);
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    var left = new BlockCell(x, 0, z);
                    var right = new BlockCell(-x, 0, 1);
                    var independent = CollisionSweep.first(moving, BlockRegion.of(left), target, BlockRegion.of(right));
                    assertEquals(independent, pair.first(left, right));
                }
            }
        }
    }

    private static CollisionSweep.Motion motion(double x, double y, double z, WorldVector travel, WorldVector spin) {
        var frame = new ShipFrame(DIMENSION, ModelPoint.ORIGIN, new WorldPoint(x, y, z), Rotation.IDENTITY, 1);
        return new CollisionSweep.Motion(frame, ModelPoint.ORIGIN, travel, spin);
    }
}
