package dev.voidcraft.adapter.engine.client.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.Test;

class HullVisibilityTest {
    private static final RegionId WORLD = RegionId.local(new DimensionKey("minecraft", "overworld"));
    private static final RegionId OTHER = RegionId.local(new DimensionKey("minecraft", "the_end"));
    private static final int P = ShipBand.ORIGIN_XZ;
    private static final CellBox PLATE = new CellBox(P - 16, 1280, P - 16, P + 15, 1280, P + 15);
    private static final ShipId A = new ShipId(0, 1);
    private static final ShipId B = new ShipId(0, 2);

    private static HullPose pose(double x, double roll) {
        double half = Math.toRadians(roll) / 2;
        return new HullPose(WORLD, x, 90, -18, 0, 0, Math.sin(half), Math.cos(half), 20, 0, 0, 0, 0,
                Math.toRadians(20));
    }

    @Test
    void theCameraSeesTheRotatedPlateThroughAllSixtyDegrees() {
        for (int frame = 0; frame <= 180; frame++) {
            var pose = pose(29999000 + frame / 3.0, frame / 3.0);
            var bounds = HullVisibility.bounds(pose, PLATE);
            double height = 32 * Math.sin(Math.toRadians(frame / 3.0)) + Math.cos(Math.toRadians(frame / 3.0));
            assertEquals(height, bounds.max().y() - bounds.min().y(), 1e-8);
            for (int x : new int[] {-16, 16}) {
                for (int y : new int[] {0, 1}) {
                    for (int z : new int[] {-16, 16}) {
                        var corner = pose.toWorld(new ModelPoint(P + x, 1280 + y, P + z));
                        assertTrue(corner.x() >= bounds.min().x() && corner.x() <= bounds.max().x());
                        assertTrue(corner.y() >= bounds.min().y() && corner.y() <= bounds.max().y());
                        assertTrue(corner.z() >= bounds.min().z() && corner.z() <= bounds.max().z());
                    }
                }
            }
        }
    }

    @Test
    void twoCamerasHaveIndependentListsAndOppositeGlassOrder() {
        var first = new HullStepGate.Section(A, 13);
        var second = new HullStepGate.Section(B, 13);
        var left = new HullVisibility(WORLD, new WorldPoint(-60, 90, -18), box -> true);
        var right = new HullVisibility(WORLD, new WorldPoint(60, 90, -18), box -> true);
        for (var camera : List.of(left, right)) {
            camera.visit(second, pose(20, 60), PLATE);
            camera.visit(first, pose(-20, 60), PLATE);
        }
        var view = left.finish();
        assertEquals(List.of(first, second), view.opaque());
        assertEquals(List.of(second, first), view.translucent());
        assertEquals(List.of(first, second), right.finish().translucent());
        assertThrows(UnsupportedOperationException.class, () -> view.opaque().clear());
        assertThrows(UnsupportedOperationException.class, () -> view.translucent().clear());
    }

    @Test
    void aVisibleEdgeCountsAndTheOtherRegionDoesNot() {
        var section = new HullStepGate.Section(A, 0);
        var camera = new HullVisibility(WORLD, WorldPoint.ORIGIN, box -> box.min().x() < 10);
        camera.visit(section, pose(20, 0), PLATE);
        camera.visit(new HullStepGate.Section(B, 0), pose(40, 0), PLATE);
        assertEquals(List.of(section), camera.finish().opaque());
        var other = new HullVisibility(OTHER, WorldPoint.ORIGIN, box -> true);
        other.visit(section, pose(0, 0), PLATE);
        assertTrue(other.finish().opaque().isEmpty());
    }

    @Test
    void equalDepthUsesPermanentIdentityAndThenSectionNumber() {
        var camera = new HullVisibility(WORLD, WorldPoint.ORIGIN, box -> true);
        var low = new HullStepGate.Section(A, 1);
        var high = new HullStepGate.Section(A, 2);
        var other = new HullStepGate.Section(B, 1);
        for (var section : List.of(other, high, low)) {
            camera.visit(section, pose(20, 0), PLATE);
        }
        assertEquals(List.of(low, high, other), camera.finish().translucent());
    }
}
