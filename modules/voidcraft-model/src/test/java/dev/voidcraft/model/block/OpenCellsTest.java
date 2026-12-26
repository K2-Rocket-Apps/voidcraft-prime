package dev.voidcraft.model.block;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenCellsTest {

    private static final BlockCell CELL = new BlockCell(1, 2, 3);

    /** The Ship API answers "solid" for every block that is not air, water and fire included. */
    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    void waterLavaAndFireHoldNoBlock(String filling) {
        assertFalse(OpenCells.holdsBlock(new BlockSample(CELL, new BlockTypeId("minecraft", filling), true)));
    }

    @Test
    void aBlockIsOneAndAnEmptyCellIsNot() {
        assertTrue(OpenCells.holdsBlock(new BlockSample(CELL, new BlockTypeId("minecraft", "chest"), true)));
        assertTrue(OpenCells.holdsBlock(new BlockSample(CELL, new BlockTypeId("voidcraft", "breach_field"), true)),
                "a breach field stops what comes at it");
        assertFalse(OpenCells.holdsBlock(BlockSample.empty(CELL)));
    }
}
