package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: a hull's colours folded into at most 128 cells a side.
 *
 * <p>Red without the code: without {@link FarHullGrid} nothing compiles; with a fixed one-block cell, the Cosco-length
 * case allocates 523 cells a side. How a cell's colour is chosen from its blocks is {@code FarHullLitShareTest}'s.
 */
class FarHullGridTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId WINDOW = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId BARRIER = new BlockTypeId("minecraft", "barrier");

    private static final FarHullPalette TINTS = type -> type.equals(PLATE) ? 0x707070
            : type.equals(WINDOW) ? 0x99ccff | FarHullLevel.LIT : FarHullPalette.INVISIBLE;

    @Test
    @DisplayName("a 523-block hull is folded into cells of five blocks, 105 a side")
    void aCapitalHullIsCoarse() {
        FarHullGrid grid = new FarHullGrid(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(80, 60, 522)),
                TINTS);
        assertEquals(5, grid.cellBlocks());
        assertEquals(105, grid.sizeZ());
        assertTrue(grid.sizeX() <= FarHullLevel.MAX_SIZE && grid.sizeY() <= FarHullLevel.MAX_SIZE);
    }

    @Test
    @DisplayName("a cell takes one of its own blocks' colours; an invisible block is not folded at all")
    void aCellTakesOneOfItsBlocksAndInvisibleIsSkipped() {
        FarHullGrid grid = new FarHullGrid(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(255, 0, 0)),
                TINTS);
        assertEquals(2, grid.cellBlocks());
        BlockSection.Entry plate = new BlockSection.Entry(PLATE, true, Optional.empty());
        BlockSection.Entry window = new BlockSection.Entry(WINDOW, true, Optional.empty());
        BlockSection.Entry barrier = new BlockSection.Entry(BARRIER, true, Optional.empty());
        short[] indices = new short[BlockSection.CELLS];
        indices[BlockSection.index(0, 0, 0)] = 2;
        indices[BlockSection.index(1, 0, 0)] = 1;
        indices[BlockSection.index(2, 0, 0)] = 3;
        grid.accept(BlockSection.of(new BlockCell(0, 0, 0),
                List.of(BlockSection.Entry.AIR, plate, window, barrier), indices));
        FarHullGrid.Sealed sealed = grid.seal();
        assertEquals(2, sealed.solidBlocks(), "the barrier is not drawn");
        int chosen = sealed.palette()[sealed.at(0, 0, 0)];
        assertTrue(chosen == 0x707070 || chosen == (0x99ccff | FarHullLevel.LIT), "the cell is plate or window");
        boolean windowFirst = FarHullGrid.key(0, 0, 0) <= FarHullGrid.key(1, 0, 0);
        assertEquals(windowFirst ? 0x99ccff | FarHullLevel.LIT : 0x707070, chosen,
                "the block with the lesser key decides the cell");
        assertEquals(0, sealed.at(1, 0, 0), "the cell of the barrier stays empty");
    }

    @Test
    @DisplayName("more than 63 colours share the nearest held one rather than overflow the palette")
    void aFullPaletteSharesColours() {
        FarHullPalette many = type -> Integer.parseInt(type.path());
        FarHullGrid grid = new FarHullGrid(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 0, 15)),
                many);
        List<BlockSection.Entry> palette = new java.util.ArrayList<>();
        palette.add(BlockSection.Entry.AIR);
        short[] indices = new short[BlockSection.CELLS];
        for (int i = 0; i < 100; i++) {
            palette.add(new BlockSection.Entry(new BlockTypeId("test", Integer.toString(i * 0x020202)), true,
                    Optional.empty()));
            indices[BlockSection.index(i % 16, 0, i / 16)] = (short) (i + 1);
        }
        grid.accept(BlockSection.of(new BlockCell(0, 0, 0), palette, indices));
        assertEquals(FarHullLevel.MAX_PALETTE + 1, grid.seal().palette().length);
    }
}
