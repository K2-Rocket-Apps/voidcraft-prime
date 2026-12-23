package dev.voidcraft.adapter.fabric.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class CameraCollisionGeometryTest {

    @Test
    void twoMovingShipsApproachFromAftBowSidesAndObliqueAngles() {
        // Both ships move/turn each frame. Their unrelated shipyard coordinates must never become world positions.
        double yard = 28_000_000;
        AABB hull = new AABB(yard, 0, yard, yard + 1, 1, yard + 1);
        for (double angle : new double[] {0, 90, 180, 270, 37}) {
            for (int frame = 0; frame < 30; frame++) {
                double scale = frame % 2 == 0 ? 1.0 : 0.5;
                Matrix4d other = new Matrix4d().translation(29_900_000 + frame, 80, -20 + frame * 0.3)
                        .rotateY(Math.toRadians(angle + frame)).rotateX(0.2).rotateZ(-0.3).scale(scale)
                        .translate(-yard, 0, -yard);
                double radians = Math.toRadians(angle);
                Vec3 direction = new Vec3(Math.sin(radians), 0, Math.cos(radians));
                Vec3 localCentre = new Vec3(yard + 0.5, 0.5, yard + 0.5);
                Vec3 start = point(other, localCentre.subtract(direction.scale(5 - frame * 0.1)));
                Matrix4d carrying = new Matrix4d().translation(start.x, start.y, start.z)
                        .rotateY(Math.toRadians(frame * 2)).translate(yard, 0, -yard);
                Vec3 centre = point(carrying, new Vec3(-yard, 0, yard));
                Vec3 idealEye = point(other, localCentre.add(direction.scale(5)));
                Function<BlockPos, VoxelShape> blocks = pos -> pos.getX() == (int) yard && pos.getY() == 0
                        && pos.getZ() == (int) yard ? Shapes.block() : Shapes.empty();
                double fraction = CameraCollisionGeometry.sweep(centre, idealEye, 0.2, other, hull,
                        blocks, new CameraCollisionGeometry.Budget());
                Vec3 localFrom = localCentre.subtract(direction.scale(5 - frame * 0.1));
                Vec3 localTo = localCentre.add(direction.scale(5));
                Vec3 expectedHit = hull.inflate(0.2 / scale).clip(localFrom, localTo).orElseThrow();
                double expected = localFrom.distanceTo(expectedHit) / localFrom.distanceTo(localTo);
                assertEquals(expected, fraction, 2e-7, "angle=" + angle + " frame=" + frame);
                assertTrue(fraction < 1, "the old unchecked eye ends beyond the solid hull");
            }
        }
    }

    @Test
    void clearanceCatchesThinGeometryBesideTheCentreRay() {
        VoxelShape pane = Shapes.box(0.62, 0.45, 0, 0.66, 0.55, 0.05);
        double hit = sweep(new Vec3(0.5, 0.5, -2), new Vec3(0.5, 0.5, 2), pos ->
                pos.equals(BlockPos.ZERO) ? pane : Shapes.empty());
        assertEquals(0.45, hit, 1e-8);
    }

    @Test
    void overhangingFenceAndWallTopsObstructEvenOutsideTheStoredBlockBound() {
        assertEquals(0.45, sweep(new Vec3(0.5, 1.6, -2), new Vec3(0.5, 1.6, 2), pos ->
                pos.equals(BlockPos.ZERO) ? Shapes.box(0, 0, 0, 1, 1.5, 1) : Shapes.empty()), 1e-8);
    }

    @Test
    void aMovingPistonCanCarryItsVisualShapeAFullCellOutsideTheStoredBlock() {
        assertEquals(0.45, sweep(new Vec3(-0.9, 0.5, -2), new Vec3(-0.9, 0.5, 2), pos ->
                pos.equals(BlockPos.ZERO) ? Shapes.box(-1, 0, 0, 0, 1, 1) : Shapes.empty()), 1e-8);
    }

    @Test
    void aPistonMovingAWallAlsoCarriesTheWallsExistingOverhang() {
        assertEquals(0.45, sweep(new Vec3(0.5, 2.4, -2), new Vec3(0.5, 2.4, 2), pos ->
                pos.equals(BlockPos.ZERO) ? Shapes.box(0, 1, 0, 1, 2.5, 1) : Shapes.empty()), 1e-8);
    }

    @Test
    void emptyBoundsAndOpenPartsOfBlockShapesDoNotObstruct() {
        Vec3 from = new Vec3(0.5, 0.8, -2);
        Vec3 to = new Vec3(0.5, 0.8, 2);
        assertEquals(1, sweep(from, to, pos -> Shapes.empty()));
        assertEquals(1, sweep(from, to, pos -> pos.equals(BlockPos.ZERO)
                ? Shapes.box(0, 0, 0, 1, 0.5, 1) : Shapes.empty()));
    }

    @Test
    void initialOverlapAndZeroLengthCheckAreNotReportedClear() {
        Function<BlockPos, VoxelShape> blocks = pos -> pos.equals(BlockPos.ZERO)
                ? Shapes.block() : Shapes.empty();
        Vec3 embedded = new Vec3(0.5, 0.5, 0.5);
        assertEquals(0, sweep(embedded, new Vec3(0.5, 0.5, 5), blocks));
        assertEquals(0, sweep(embedded, embedded, blocks));
        assertEquals(1, sweep(new Vec3(2, 2, 2), new Vec3(2, 2, 2), blocks));
    }

    @Test
    void carryingShipAnchorIsOutsideItsRotatedExpandedHull() {
        Matrix4d transform = new Matrix4d().translation(10, 20, 30).rotateY(0.6).rotateZ(0.4);
        AABB hull = new AABB(-10, -5, -20, 10, 5, 20);
        Vec3 centre = point(transform, Vec3.ZERO);
        Vec3 eye = point(transform, new Vec3(0, 14, -40));
        double fraction = CameraCollisionGeometry.exteriorFraction(centre, eye, 0.3, transform, hull);
        Vec3 anchor = centre.lerp(eye, fraction);
        Vec3 local = point(new Matrix4d(transform).invert(), anchor);
        assertTrue(local.z < -20.3 || local.y > 5.3);
        assertTrue(fraction > 0 && fraction < 1);
    }

    @Test
    void fullCurrentProjectionProtectsWideScreenNearPlaneCorners() {
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(110), 32f / 9f, 0.05f, 1000);
        double radius = CameraCollisionGeometry.nearPlaneRadius(projection);
        assertTrue(radius > 0.268 && radius < 0.31, "must cover more than vanilla's 0.1 m probes: " + radius);
    }

    @Test
    void workIsBoundedAndMissedRenderBoundsNeverReadBlocks() {
        AtomicInteger reads = new AtomicInteger();
        Function<BlockPos, VoxelShape> blocks = pos -> { reads.incrementAndGet(); return Shapes.empty(); };
        CameraCollisionGeometry.Budget budget = new CameraCollisionGeometry.Budget();
        double clear = CameraCollisionGeometry.sweep(new Vec3(0, 0, 0), new Vec3(400, 140, 0), 0.2,
                new Matrix4d(), null, blocks, budget);
        assertEquals(1, clear);
        // Include the neighbouring cell from which a moving piston can protrude, with no repeated block reads.
        assertTrue(reads.get() < 12_000, "only cells touched by the clearance/overhang volume: " + reads);
        int before = reads.get();
        assertEquals(1, CameraCollisionGeometry.sweep(new Vec3(0, 0, 0), new Vec3(400, 140, 0), 0.2,
                new Matrix4d().translation(1000, 0, 0), new AABB(0, 0, 0, 10, 10, 10), blocks, budget));
        assertEquals(before, reads.get());
        for (int i = 0; i < 100; i++) {
            CameraCollisionGeometry.sweep(new Vec3(0, 0, 0), new Vec3(400, 140, 0), 0.2,
                    new Matrix4d(), null, blocks, budget);
        }
        assertTrue(budget.exhausted());
        assertEquals(0, CameraCollisionGeometry.sweep(Vec3.ZERO, new Vec3(400, 0, 0), 0.2,
                new Matrix4d(), null, blocks, budget), "unknown space cannot become clear on exhaustion");
    }

    private static double sweep(Vec3 from, Vec3 to, Function<BlockPos, VoxelShape> blocks) {
        return CameraCollisionGeometry.sweep(from, to, 0.2, new Matrix4d(),
                new AABB(0, 0, 0, 1, 1, 1), blocks, new CameraCollisionGeometry.Budget());
    }

    private static Vec3 point(Matrix4d matrix, Vec3 point) {
        Vector3d result = matrix.transformPosition(new Vector3d(point.x, point.y, point.z));
        return new Vec3(result.x, result.y, result.z);
    }
}
