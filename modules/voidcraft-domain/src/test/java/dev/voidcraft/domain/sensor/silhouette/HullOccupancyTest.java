package dev.voidcraft.domain.sensor.silhouette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0133: a hull's silhouette is its exterior shell, never its interior. */
class HullOccupancyTest {

    private static final BlockRegion BOX = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 5, 31));

    /**
     * A closed 10 x 6 x 32 hull, a block to a cell at the 32-cell grid: walls one block thick, a bulkhead across its
     * middle, and a pillar in the fore room.
     */
    private static HullOccupancy sealedHull() {
        HullOccupancy hull = new HullOccupancy(BOX, 32);
        for (int x = 0; x <= 9; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = 0; z <= 31; z++) {
                    boolean wall = x == 0 || x == 9 || y == 0 || y == 5 || z == 0 || z == 31;
                    boolean bulkhead = z == 16;
                    boolean pillar = x == 4 && z == 8;
                    if (wall || bulkhead || pillar) {
                        hull.mark(x, y, z);
                    }
                }
            }
        }
        return hull;
    }

    @Test
    void aSealedInteriorIsNeverInTheShell() {
        HullSilhouette shell = sealedHull().shell();
        assertEquals(10, shell.sizeX());
        assertEquals(6, shell.sizeY());
        assertEquals(32, shell.sizeZ());
        // The outer walls are there...
        assertTrue(shell.occupied(0, 3, 3));
        assertTrue(shell.occupied(9, 3, 3));
        assertTrue(shell.occupied(5, 5, 24));
        // ...and nothing inside them: not the bulkhead, not the pillar, not the rooms' air.
        for (int x = 1; x <= 8; x++) {
            for (int y = 1; y <= 4; y++) {
                for (int z = 1; z <= 30; z++) {
                    assertFalse(shell.occupied(x, y, z), "interior cell " + x + "," + y + "," + z);
                }
            }
        }
        int surface = 10 * 6 * 32 - 8 * 4 * 30;
        assertEquals(surface, shell.cells());
    }

    @Test
    void aBreachOpensTheRoomBehindItToTheOutside() {
        HullOccupancy breached = new HullOccupancy(BOX, 32);
        for (int x = 0; x <= 9; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = 0; z <= 31; z++) {
                    boolean wall = x == 0 || x == 9 || y == 0 || y == 5 || z == 0 || z == 31;
                    boolean hole = x == 0 && y == 2 && z == 4;
                    boolean pillars = x == 4 && (z == 8 || z == 24);
                    if ((wall && !hole) || z == 16 || pillars) {
                        breached.mark(x, y, z);
                    }
                }
            }
        }
        HullSilhouette shell = breached.shell();
        assertFalse(shell.occupied(0, 2, 4), "the hole itself");
        // Through the hole the fore room is outside now: its pillar and the bulkhead's fore face show...
        assertTrue(shell.occupied(4, 2, 8), "the pillar seen through the breach");
        assertTrue(shell.occupied(5, 2, 16), "the bulkhead's fore face");
        // ...and the aft room, still sealed, does not: its pillar is structure nobody outside can see.
        assertFalse(shell.occupied(4, 2, 24));
    }

    @Test
    void aLongHullKeepsItsProportionsAtTheCoarseGrid() {
        BlockRegion extent = BlockRegion.between(new BlockCell(-40, 10, -100), new BlockCell(39, 29, 99));
        HullOccupancy hull = new HullOccupancy(extent, 16);
        hull.mark(-40, 10, -100);
        hull.mark(39, 29, 99);
        // 200 blocks long in exactly 16 cells: 12.5-block cells, so 80 x 20 x 200 is 7 x 2 x 16.
        assertEquals(12.5, hull.cellSize(), 1e-9);
        HullSilhouette shell = hull.shell();
        assertEquals(16, shell.resolution());
        assertEquals(7, shell.sizeX());
        assertEquals(2, shell.sizeY());
        assertEquals(16, shell.sizeZ());
        assertTrue(shell.occupied(0, 0, 0));
        assertTrue(shell.occupied(6, 1, 15));
        assertEquals(2, shell.cells());
    }

    @Test
    void aShortHullIsSpreadOverTheWholeGridSoItsLengthIsNotTold() {
        // Eight blocks long at the 32-cell grid: each block covers four cells, and the grid is 32 long, not 8.
        HullOccupancy hull = new HullOccupancy(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(1, 1, 7)), 32);
        for (int z = 0; z <= 7; z++) {
            hull.mark(0, 0, z);
        }
        HullSilhouette shell = hull.shell();
        assertEquals(32, shell.sizeZ());
        assertEquals(8, shell.sizeX());
        assertEquals(0.25, hull.cellSize(), 1e-9);
        assertTrue(shell.occupied(0, 0, 31));
        assertFalse(shell.occupied(4, 0, 0), "the empty half of the beam's width");
    }

    @Test
    void aSectionIsReadByItsSolidBlocksOnly() {
        BlockSection.Entry stone =
                new BlockSection.Entry(new BlockTypeId("minecraft", "stone"), true, Optional.empty());
        BlockSection.Entry glassPane =
                new BlockSection.Entry(new BlockTypeId("minecraft", "light"), false, Optional.empty());
        short[] indices = new short[BlockSection.CELLS];
        indices[BlockSection.index(1, 2, 3)] = 1;
        indices[BlockSection.index(4, 4, 4)] = 2;
        BlockSection section = BlockSection.of(new BlockCell(0, 0, 0),
                List.of(BlockSection.Entry.AIR, stone, glassPane), indices);
        HullOccupancy hull = new HullOccupancy(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(15, 15, 15)), 16);
        hull.accept(section);
        HullSilhouette shell = hull.shell();
        assertEquals(1, shell.cells());
        assertTrue(shell.occupied(1, 2, 3));
        assertFalse(shell.occupied(4, 4, 4), "a non-solid block is not structure");
    }
}
