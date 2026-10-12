package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShipMonitorHullTest {

    @Test
    void theActualOccupiedCellsDetermineDifferentHullsInTheSameExtent() {
        BlockRegion extent = box(1000, 80, -2000, 1016, 84, -1984);
        ShipMonitorHull.HullBins slender = new ShipMonitorHull.HullBins(extent);
        ShipMonitorHull.HullBins broad = new ShipMonitorHull.HullBins(extent);
        for (int x = 1000; x <= 1016; x++) {
            slender.add(x, 82, -1992);
            for (int z = -2000; z <= -1984; z++) {
                broad.add(x, 82, z);
            }
        }
        assertEquals(17, slender.occupiedBlocks());
        assertEquals(289, broad.occupiedBlocks());
        assertNotEquals(slender.points(), broad.points(), "a shared bounding box is not a hull shape");
        assertFalse(slender.coarse());
    }

    @Test
    void aOneBlockThinShipAtLargeShipyardCoordinatesIsNotSampledAway() {
        BlockRegion extent = box(-28_672_013, 60, 12_288_005,
                -28_671_814, 60, 12_288_204);
        ShipMonitorHull.HullBins hull = new ShipMonitorHull.HullBins(extent);
        for (int x = extent.min().x(); x <= extent.max().x(); x++) {
            hull.add(x, 60, 12_288_005);
        }
        assertEquals(200, hull.occupiedBlocks());
        assertEquals(24, hull.points().size());
        assertTrue(hull.coarse());
        assertTrue(hull.points().stream().allMatch(p -> p.y() == 0));
    }

    @Test
    void normalizedPointsKeepTheRealShipLocalAspectRatio() {
        ShipMonitorHull.HullBins hull = new ShipMonitorHull.HullBins(box(0, 0, 0, 99, 9, 9));
        hull.add(0, 0, 0);
        hull.add(99, 9, 9);
        List<ShipMonitorHull.Point> points = hull.points();
        assertEquals(2, points.size());
        assertTrue(points.stream().allMatch(p -> Math.abs(p.y()) < 0.1f));
        assertTrue(points.stream().allMatch(p -> Math.abs(p.z()) < 0.1f));
        assertTrue(points.stream().anyMatch(p -> Math.abs(p.x()) > 0.9f));
    }

    @Test
    void theDisplayIsBoundedAndSnapshotsDoNotChangeWithLaterScans() {
        BlockRegion extent = box(0, 0, 0, 63, 31, 63);
        ShipMonitorHull.HullBins first = new ShipMonitorHull.HullBins(extent);
        for (int x = 0; x <= 63; x++) {
            for (int y = 0; y <= 31; y++) {
                for (int z = 0; z <= 63; z++) {
                    if (x == 0 || x == 63 || y == 0 || y == 31 || z == 0 || z == 63) {
                        first.add(x, y, z);
                    }
                }
            }
        }
        List<ShipMonitorHull.Point> original = first.points();
        assertTrue(original.size() <= ShipMonitorHull.MAX_POINTS);
        assertTrue(first.coarse());
        ShipMonitorHull.Snapshot frozen = new ShipMonitorHull.Snapshot(7, 1,
                ShipMonitorHull.Status.COARSE, original, 64, 32, 64, first.occupiedBlocks());
        ShipMonitorHull.HullBins changed = new ShipMonitorHull.HullBins(extent);
        changed.add(12, 10, 12);
        assertNotEquals(original, changed.points());
        assertEquals(original, frozen.points());
        assertThrows(UnsupportedOperationException.class,
                () -> frozen.points().add(new ShipMonitorHull.Point(0, 0, 0)));
        ArrayList<ShipMonitorHull.Point> mutable = new ArrayList<>(original);
        ShipMonitorHull.Snapshot copy = new ShipMonitorHull.Snapshot(7, 2,
                ShipMonitorHull.Status.READY, mutable, 64, 32, 64, 1);
        mutable.clear();
        assertEquals(original, copy.points());
    }

    private static BlockRegion box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x1, y1, z1));
    }
}
