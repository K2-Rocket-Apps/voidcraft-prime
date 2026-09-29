package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's read of the client's blocks (ADR-0084): bounded per step, exact when finished, and
 * comparing itself with the last pass so an unchanged hull reports nothing to rebuild.
 */
class HullScanTest {

    private static final HullFixtures.Shape NO_FACING = (x, y, z) -> 0;

    @Test
    @DisplayName("no step reads past its cell budget, and the finished pass holds every block")
    void stepsAreBounded() {
        BlockRegion extent = HullFixtures.box(-30, 5, 100, 97, 70, 190);
        HullFixtures.Shape shape = HullFixtures.random(21L, 0.3);
        HullScan scan = new HullScan(extent, null);
        int budget = 5 * HullScan.SECTION_COST + 100;
        int steps = 0;
        int most = 0;
        while (!scan.done()) {
            int spent = scan.step(HullFixtures.reader(shape, NO_FACING), budget, () -> false);
            most = Math.max(most, spent);
            assertTrue(spent <= budget, "a step cost " + spent + " against " + budget);
            assertTrue(spent > 0, "every step moves the pass on");
            steps++;
        }
        assertTrue(steps > 1, "the pass took several frames");
        HullScan.Result result = scan.result();
        assertTrue(result.changed(), "a first pass is all change");
        assertEquals(result.voxels().sectionCount(), result.dirtySections().cardinality());
        HullVoxels expected = HullFixtures.voxels(extent, shape);
        for (int section = 0; section < expected.sectionCount(); section++) {
            assertTrue(expected.sameSection(result.voxels(), section), "section " + section);
        }
        assertTrue(result.voxels().frozen(), "handed over frozen");
        System.out.printf("[hologram-scan] %d steps, at most %d of %d cells a step%n", steps, most, budget);
    }

    @Test
    @DisplayName("a step stops the moment its clock runs out, after one section")
    void stepsStopOnTime() {
        HullScan scan = new HullScan(HullFixtures.box(0, 0, 0, 63, 63, 63), null);
        AtomicInteger read = new AtomicInteger();
        HullScan.SectionReader counting = (sx, sy, sz, codes, facings) -> {
            read.incrementAndGet();
            return false;
        };
        scan.step(counting, Integer.MAX_VALUE, () -> true);
        assertEquals(1, read.get());
    }

    @Test
    @DisplayName("an unchanged hull reports nothing changed; one block changed names exactly its section")
    void rescansFindOnlyWhatChanged() {
        BlockRegion extent = HullFixtures.box(-20, 0, -20, 43, 31, 43);
        HullFixtures.Shape shape = HullFixtures.random(8L, 0.4);
        HullScan.Result first = scanAll(extent, shape, null);
        HullScan.Result same = scanAll(extent, shape, first.voxels());
        assertFalse(same.changed());
        assertTrue(same.dirtySections().isEmpty());
        HullFixtures.Shape moved = (x, y, z) -> x == 5 && y == 17 && z == -3 ? (shape.code(x, y, z) == 0
                ? HullFixtures.HULL : 0) : shape.code(x, y, z);
        HullScan.Result changed = scanAll(extent, moved, first.voxels());
        assertTrue(changed.changed());
        assertEquals(1, changed.dirtySections().cardinality());
        int section = changed.dirtySections().nextSetBit(0);
        HullVoxels voxels = changed.voxels();
        assertEquals(Math.floorDiv(5, 16), voxels.worldSectionX(section));
        assertEquals(Math.floorDiv(17, 16), voxels.worldSectionY(section));
        assertEquals(Math.floorDiv(-3, 16), voxels.worldSectionZ(section));
        HullScan.Result cleared = scanAll(extent, (x, y, z) -> y < 16 ? shape.code(x, y, z) : 0, first.voxels());
        assertTrue(cleared.dirtySections().cardinality() > 0, "a section emptied since is dirty too");
    }

    @Test
    @DisplayName("mounts' facings and power blocks are collected on the way")
    void collectsAimsAndPower() {
        BlockRegion extent = HullFixtures.box(0, 0, 0, 20, 5, 20);
        HullFixtures.Shape shape = (x, y, z) -> y != 0 ? 0 : x == 3 && z == 4 ? HullFixtures.WEAPONS
                : x % 5 == 0 ? HullFixtures.POWER : HullFixtures.HULL;
        HullFixtures.Shape facing = (x, y, z) -> x == 3 && y == 0 && z == 4 ? BlockFacing.NORTH.ordinal() + 1 : 0;
        HullScan scan = new HullScan(extent, null);
        while (!scan.done()) {
            scan.step(HullFixtures.reader(shape, facing), HullScan.SECTION_COST, () -> false);
        }
        HullScan.Result result = scan.result();
        assertEquals(1, result.aims().size());
        assertEquals(new HullScan.Aim(new BlockCell(3, 0, 4), BlockFacing.NORTH, SchematicPalette.Family.WEAPONS),
                result.aims().get(0));
        assertEquals(5 * 21, result.power().size());
        assertTrue(result.powerComplete());
    }

    @Test
    @DisplayName("past its cap the power set says it is incomplete, so the walk names nothing dark")
    void powerCapIsReported() {
        BlockRegion extent = HullFixtures.box(0, 0, 0, 79, 79, 47);
        HullScan.Result result = scanAll(extent, (x, y, z) -> HullFixtures.POWER, null);
        assertEquals(HullScan.MAX_POWER_CELLS, result.power().size());
        assertFalse(result.powerComplete());
    }

    static HullScan.Result scanAll(BlockRegion extent, HullFixtures.Shape shape, HullVoxels previous) {
        HullScan scan = new HullScan(extent, previous);
        while (!scan.done()) {
            scan.step(HullFixtures.reader(shape, NO_FACING), 262_144, () -> false);
        }
        return scan.result();
    }
}
