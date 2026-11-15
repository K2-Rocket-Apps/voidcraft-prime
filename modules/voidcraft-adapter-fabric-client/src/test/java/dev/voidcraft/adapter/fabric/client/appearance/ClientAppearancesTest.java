package dev.voidcraft.adapter.fabric.client.appearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.model.appearance.ChunkCellKey;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the chunk mesher is told to draw at a restyled cell, from what the server sent. */
class ClientAppearancesTest {

    private static final BlockPos CELL = new BlockPos(-30, 70, 18);

    @BeforeAll
    static void bootstrapVanilla() {
        VanillaRegistries.bootstrap();
    }

    @AfterEach
    void clear() {
        ClientAppearances.clear();
    }

    private static AppearanceChunkPayload payload(boolean replace, BlockPos pos, Block original, BlockState look) {
        return new AppearanceChunkPayload(pos.getX() >> 4, pos.getZ() >> 4, replace,
                new int[] {BuiltInRegistries.BLOCK.getId(original)}, new int[] {Block.getId(look)},
                new int[] {ChunkCellKey.of(pos.getX(), pos.getY(), pos.getZ())}, new int[] {1});
    }

    private static BlockState drawn(BlockPos pos, BlockState real) {
        return ClientAppearances.drawn(pos, real, ClientAppearances.view(pos.getX() >> 4, pos.getZ() >> 4),
                ClientAppearances.preview());
    }

    @Test
    @DisplayName("nothing is asked of a mesh while no cell is restyled")
    void emptyStoreIsFree() {
        assertFalse(ClientAppearances.anything());
        assertNull(RegionWindow.capture(0, 0));
        assertSame(Blocks.STONE.defaultBlockState(), drawn(CELL, Blocks.STONE.defaultBlockState()));
    }

    @Test
    @DisplayName("a restyled cell is drawn as its appearance, following the real block's state")
    void restyledCellIsDrawnAsItsAppearance() {
        ClientAppearances.apply(payload(true, CELL, Blocks.OAK_LOG, Blocks.BIRCH_LOG.defaultBlockState()));
        BlockState real = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
        BlockState shown = drawn(CELL, real);
        assertSame(Blocks.BIRCH_LOG, shown.getBlock());
        assertEquals(Direction.Axis.Z, shown.getValue(RotatedPillarBlock.AXIS));
        assertSame(shown, drawn(CELL, real), "the merged state is cached for the same real state");
        assertSame(Blocks.BIRCH_LOG.defaultBlockState(), ClientAppearances.wornAt(CELL));
        RegionWindow window = RegionWindow.capture((CELL.getX() >> 4) - 1, (CELL.getZ() >> 4) - 1);
        assertTrue(window.restyled(CELL));
        assertFalse(window.restyled(CELL.above()));
        assertSame(Blocks.BIRCH_LOG, window.drawn(CELL, real).getBlock());
    }

    @Test
    @DisplayName("a record made for another block never restyles the block the cell holds now")
    void staleRecordIsIgnored() {
        ClientAppearances.apply(payload(true, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        assertSame(Blocks.GLASS, drawn(CELL, Blocks.STONE.defaultBlockState()).getBlock());
        assertSame(Blocks.DIRT.defaultBlockState(), drawn(CELL, Blocks.DIRT.defaultBlockState()));
    }

    @Test
    @DisplayName("a removal restores the look, a replacing snapshot clears the column, and a forget drops it")
    void removalsAndSnapshots() {
        ClientAppearances.apply(payload(true, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        int key = ChunkCellKey.of(CELL.getX(), CELL.getY(), CELL.getZ());
        ClientAppearances.apply(new AppearanceChunkPayload(CELL.getX() >> 4, CELL.getZ() >> 4, false, new int[0],
                new int[0], new int[] {key}, new int[] {0}));
        assertSame(Blocks.STONE.defaultBlockState(), drawn(CELL, Blocks.STONE.defaultBlockState()));
        assertEquals(0, ClientAppearances.columns(), "an emptied column is dropped");

        ClientAppearances.apply(payload(true, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        BlockPos other = CELL.above(3);
        ClientAppearances.apply(payload(true, other, Blocks.STONE, Blocks.TINTED_GLASS.defaultBlockState()));
        assertSame(Blocks.STONE.defaultBlockState(), drawn(CELL, Blocks.STONE.defaultBlockState()),
                "the replacing snapshot dropped the first cell");
        assertSame(Blocks.TINTED_GLASS, drawn(other, Blocks.STONE.defaultBlockState()).getBlock());
        ClientAppearances.forget(CELL.getX() >> 4, CELL.getZ() >> 4);
        assertFalse(ClientAppearances.anything());
    }

    @Test
    @DisplayName("an empty replacing snapshot clears a column, and a change to a column never sent is ignored")
    void emptySnapshotAndUnsentColumns() {
        ClientAppearances.apply(payload(true, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        ClientAppearances.apply(new AppearanceChunkPayload(CELL.getX() >> 4, CELL.getZ() >> 4, true, new int[0],
                new int[0], new int[0], new int[0]));
        assertFalse(ClientAppearances.anything());
        // No client level holds this column, so a lone change to it is not kept.
        ClientAppearances.apply(payload(false, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        assertFalse(ClientAppearances.anything());
    }

    @Test
    @DisplayName("mesher threads sharing one record always get a state drawn for the real state they asked about")
    void sharedCellIsConsistentAcrossThreads() throws Exception {
        ClientAppearances.apply(payload(true, CELL, Blocks.OAK_STAIRS, Blocks.STONE_STAIRS.defaultBlockState()));
        BlockState east = Blocks.OAK_STAIRS.defaultBlockState().setValue(
                net.minecraft.world.level.block.StairBlock.FACING, Direction.EAST);
        BlockState west = Blocks.OAK_STAIRS.defaultBlockState().setValue(
                net.minecraft.world.level.block.StairBlock.FACING, Direction.WEST);
        java.util.concurrent.atomic.AtomicInteger wrong = new java.util.concurrent.atomic.AtomicInteger();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            BlockState real = t % 2 == 0 ? east : west;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 20_000; i++) {
                    BlockState shown = drawn(CELL, real);
                    if (shown.getValue(net.minecraft.world.level.block.StairBlock.FACING)
                            != real.getValue(net.minecraft.world.level.block.StairBlock.FACING)) {
                        wrong.incrementAndGet();
                    }
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(0, wrong.get());
    }

    @Test
    @DisplayName("an unknown or unwearable appearance id is ignored rather than drawn")
    void badIdsAreIgnored() {
        ClientAppearances.apply(new AppearanceChunkPayload(CELL.getX() >> 4, CELL.getZ() >> 4, true,
                new int[] {BuiltInRegistries.BLOCK.getId(Blocks.STONE)}, new int[] {Block.getId(Blocks.AIR
                        .defaultBlockState())},
                new int[] {ChunkCellKey.of(CELL.getX(), CELL.getY(), CELL.getZ())}, new int[] {1}));
        assertSame(Blocks.STONE.defaultBlockState(), drawn(CELL, Blocks.STONE.defaultBlockState()));
    }

    @Test
    @DisplayName("the preview wins over what the server sent, and a null preview cell shows the block's own look")
    void previewOverridesRecords() {
        ClientAppearances.apply(payload(true, CELL, Blocks.STONE, Blocks.GLASS.defaultBlockState()));
        Long2ObjectOpenHashMap<BlockState> overlay = new Long2ObjectOpenHashMap<>();
        overlay.put(CELL.asLong(), null);
        BlockPos fresh = CELL.east();
        overlay.put(fresh.asLong(), Blocks.OAK_PLANKS.defaultBlockState());
        ClientAppearances.showPreview(overlay);
        assertSame(Blocks.STONE.defaultBlockState(), drawn(CELL, Blocks.STONE.defaultBlockState()));
        assertSame(Blocks.OAK_PLANKS, drawn(fresh, Blocks.STONE.defaultBlockState()).getBlock());
        ClientAppearances.showPreview(null);
        assertSame(Blocks.GLASS, drawn(CELL, Blocks.STONE.defaultBlockState()).getBlock());
        assertNull(ClientAppearances.preview());
    }
}
