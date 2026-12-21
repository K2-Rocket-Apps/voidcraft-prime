package dev.voidcraft.model.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BlockSectionCaptureTest {
    private static final BlockCell MIN = new BlockCell(-32, 128, 16);
    private static final BlockSection.Entry PLATE = new BlockSection.Entry(
            new BlockTypeId("voidcraft", "hull_plating"), true, Optional.empty());

    @Test
    void recapturesAChangingHullWithoutSharingIndicesOrMergingDifferentStates() {
        var air = new Object();
        var plate = new String("plate");
        var other = new String("plate");
        var cells = new Object[BlockSection.CELLS];
        java.util.Arrays.fill(cells, air);
        var expected = new short[cells.length];
        for (int n : new int[]{7, 8, 59, 3941, 4095}) {
            cells[n] = plate;
            expected[n] = 1;
        }
        cells[15] = other;
        expected[15] = 2;
        int[] reads = {0, 0};
        BlockSection.Cells<Object> source = (x, y, z) -> {
            reads[0]++;
            return cells[(x * 16 + y) * 16 + z];
        };
        var before = BlockSection.capture(MIN, source, state -> {
            reads[1]++;
            return state == air ? BlockSection.Entry.AIR : PLATE;
        });
        assertEquals(4096, reads[0]);
        assertEquals(3, reads[1]);
        cells[7] = air;
        var after = BlockSection.capture(MIN, source, state -> state == air ? BlockSection.Entry.AIR : PLATE);
        assertEquals(BlockSection.of(MIN, List.of(BlockSection.Entry.AIR, PLATE, PLATE), expected), before);
        expected[7] = 0;
        assertEquals(BlockSection.of(MIN, List.of(BlockSection.Entry.AIR, PLATE, PLATE), expected), after);
    }

    @Test
    void supportsTheFullPaletteAndRejectsMissingSamples() {
        var full = BlockSection.capture(MIN, (x, y, z) -> new Object(), ignored -> PLATE);
        assertEquals(4096, full.palette().size());
        assertEquals(4095, full.paletteIndex(15, 15, 15));
        assertThrows(NullPointerException.class,
                () -> BlockSection.capture(MIN, (x, y, z) -> null, ignored -> PLATE));
    }
}
