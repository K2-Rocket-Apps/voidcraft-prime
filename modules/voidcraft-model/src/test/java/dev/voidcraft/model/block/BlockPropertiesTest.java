package dev.voidcraft.model.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0144: the state properties a block carries besides its facing, and the records that carry them. */
class BlockPropertiesTest {

    private static final BlockTypeId STAIRS = new BlockTypeId("minecraft", "oak_stairs");

    @Test
    @DisplayName("properties are equal and printed the same however they were given")
    void orderIsNotPartOfIdentity() {
        Map<String, String> forward = new LinkedHashMap<>();
        forward.put("half", "top");
        forward.put("shape", "straight");
        Map<String, String> backward = new LinkedHashMap<>();
        backward.put("shape", "straight");
        backward.put("half", "top");
        assertEquals(BlockProperties.of(forward), BlockProperties.of(backward));
        assertEquals(BlockProperties.of(forward).hashCode(), BlockProperties.of(backward).hashCode());
        assertEquals(List.of("half", "shape"), List.copyOf(BlockProperties.of(backward).values().keySet()));
    }

    @Test
    @DisplayName("nothing is the shared empty value, and it cannot be changed through the map")
    void noneIsShared() {
        assertSame(BlockProperties.NONE, BlockProperties.of(Map.of()));
        assertTrue(BlockProperties.NONE.isEmpty());
        BlockProperties some = BlockProperties.of(Map.of("half", "top"));
        assertThrows(UnsupportedOperationException.class, () -> some.values().put("shape", "straight"));
    }

    @Test
    @DisplayName("a property has a name and a value")
    void blankIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> BlockProperties.of(Map.of("", "top")));
        assertThrows(IllegalArgumentException.class, () -> BlockProperties.of(Map.of("half", " ")));
    }

    @Test
    @DisplayName("without leaves behind what the caller names and is the same object when nothing goes")
    void without() {
        BlockProperties both = BlockProperties.of(Map.of("open", "true", "half", "top"));
        assertEquals(BlockProperties.of(Map.of("half", "top")), both.without((name, value) -> name.equals("open")));
        assertSame(both, both.without((name, value) -> false));
        assertSame(BlockProperties.NONE, both.without((name, value) -> true));
    }

    @Test
    @DisplayName("a mutation or section entry built the old way places the type's defaults")
    void oldConstructorsMeanDefaults() {
        BlockCell cell = new BlockCell(1, 2, 3);
        assertSame(BlockProperties.NONE, new BlockMutation.SetBlock(cell, STAIRS).properties());
        assertSame(BlockProperties.NONE, new BlockMutation.SetBlock(cell, STAIRS, Optional.empty()).properties());
        assertSame(BlockProperties.NONE,
                BlockMutation.SetBlock.oriented(cell, STAIRS, BlockFacing.NORTH).properties());
        assertSame(BlockProperties.NONE, new BlockSection.Entry(STAIRS, true, Optional.empty()).properties());
        assertSame(BlockProperties.NONE, BlockSection.Entry.AIR.properties());
    }

    @Test
    @DisplayName("a section entry's properties are part of what makes two blocks the same block")
    void entriesDifferByProperties() {
        BlockProperties top = BlockProperties.of(Map.of("half", "top"));
        BlockSection.Entry plain = new BlockSection.Entry(STAIRS, true, Optional.of(BlockFacing.EAST));
        BlockSection.Entry upside = new BlockSection.Entry(STAIRS, true, Optional.of(BlockFacing.EAST), top);
        assertTrue(!plain.equals(upside));
        assertEquals(upside, new BlockSection.Entry(STAIRS, true, Optional.of(BlockFacing.EAST), top));

        // A per-cell sample is what the discovery rules read; it carries a facing and no properties.
        BlockSection section = BlockSection.of(new BlockCell(0, 0, 0), List.of(BlockSection.Entry.AIR, upside),
                indicesWithOneBlockAt(1, 2, 3));
        assertEquals(upside, section.entry(1, 2, 3));
        assertEquals(new BlockSample(new BlockCell(1, 2, 3), STAIRS, true, Optional.of(BlockFacing.EAST)),
                section.sample(1, 2, 3));
    }

    private static short[] indicesWithOneBlockAt(int dx, int dy, int dz) {
        short[] indices = new short[BlockSection.CELLS];
        indices[BlockSection.index(dx, dy, dz)] = 1;
        return indices;
    }
}
