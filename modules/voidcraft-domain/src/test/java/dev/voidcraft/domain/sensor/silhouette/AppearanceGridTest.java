package dev.voidcraft.domain.sensor.silhouette;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.transporter.AppearanceMaterial;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0154 D3: a contact's appearance shell holds her exterior and its materials, never her interior. */
class AppearanceGridTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId WINDOW = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId PHASER = new BlockTypeId("voidcraft", "phaser_array");
    private static final BlockTypeId REACTOR = new BlockTypeId("voidcraft", "reactor_core");

    /** A 10-block hollow box of plate with a window on its front, a phaser on its roof and a reactor inside. */
    private static BlockSection hull() {
        BlockSection.Entry plate = new BlockSection.Entry(PLATE, true, Optional.empty());
        BlockSection.Entry window = new BlockSection.Entry(WINDOW, true, Optional.empty());
        BlockSection.Entry phaser = new BlockSection.Entry(PHASER, true, Optional.empty());
        BlockSection.Entry reactor = new BlockSection.Entry(REACTOR, true, Optional.empty());
        short[] indices = new short[BlockSection.CELLS];
        for (int x = 0; x < 10; x++) {
            for (int y = 0; y < 10; y++) {
                for (int z = 0; z < 10; z++) {
                    boolean wall = x == 0 || y == 0 || z == 0 || x == 9 || y == 9 || z == 9;
                    if (wall) {
                        indices[BlockSection.index(x, y, z)] = 1;
                    }
                }
            }
        }
        indices[BlockSection.index(5, 5, 9)] = 2;
        indices[BlockSection.index(5, 9, 5)] = 3;
        indices[BlockSection.index(5, 5, 5)] = 4;
        return BlockSection.of(new BlockCell(0, 0, 0), List.of(BlockSection.Entry.AIR, plate, window, phaser,
                reactor), indices);
    }

    private static final BlockRegion EXTENT = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 9, 9));

    @Test
    @DisplayName("DEEP: one block a cell, the walls only, the window and plate by id, the phaser as its class")
    void deep() {
        AppearanceGrid grid = new AppearanceGrid(EXTENT, true);
        grid.accept(hull());
        HullAppearanceShell shell = grid.shell(42, 1, Optional.empty());
        assertEquals(10, shell.sizeX());
        assertEquals(1.0f, shell.cellSize());
        assertEquals(Optional.empty(), shell.at(5, 5, 5), "the reactor inside is never in the shell");
        assertEquals(Optional.of(new HullAppearanceShell.Material(AppearanceMaterial.GLASS,
                Optional.of("minecraft:glass"))), shell.at(5, 5, 9));
        assertEquals(Optional.of(new HullAppearanceShell.Material(AppearanceMaterial.WEAPON, Optional.empty())),
                shell.at(5, 9, 5), "a weapon is told as its class, not its id");
        assertEquals(Optional.of(new HullAppearanceShell.Material(AppearanceMaterial.HULL,
                Optional.of("voidcraft:hull_plate"))), shell.at(0, 3, 3));
        assertEquals(10 * 10 * 10 - 8 * 8 * 8, shell.filled(), "exactly the walls");
    }

    @Test
    @DisplayName("BETTER: classes only, and a coarse cell shows its most prominent material")
    void better() {
        BlockRegion wide = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(127, 9, 9));
        AppearanceGrid grid = new AppearanceGrid(wide, false);
        grid.accept(hull());
        HullAppearanceShell shell = grid.shell(42, 1, Optional.of(new float[] {0, 0, 0, 1}));
        assertEquals(HullAppearanceShell.MAX_BETTER, shell.sizeX(), "128 blocks fold into 64 cells");
        assertEquals(2.0f, shell.cellSize());
        assertTrue(shell.palette().stream().allMatch(material -> material.block().isEmpty()), "no ids at BETTER");
        assertEquals(Optional.empty(), shell.orientation(), "and no orientation");
        assertEquals(AppearanceMaterial.GLASS, shell.at(2, 2, 4).orElseThrow().material(),
                "the window's cell shows glass over the plate beside it");
    }

    @Test
    @DisplayName("a hull too large is folded coarser, never past the cell budget")
    void cellBudget() {
        AppearanceGrid grid = new AppearanceGrid(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(255, 255, 255)), true);
        int[] size = grid.size();
        assertTrue((long) size[0] * size[1] * size[2] <= AppearanceGrid.MAX_CELLS, java.util.Arrays.toString(size));
        assertTrue(grid.cellSize() > 1.0);
    }
}
