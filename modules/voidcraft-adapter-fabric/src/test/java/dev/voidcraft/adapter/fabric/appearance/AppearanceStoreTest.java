package dev.voidcraft.adapter.fabric.appearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.JsonOps;
import dev.voidcraft.contract.appearance.AppearanceChunkCodec;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.model.appearance.ChunkCellKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The appearance tool's server records: which blocks can be restyled and worn, how a worn look follows the real
 * block, and how a chunk's records are saved, reloaded and told to clients.
 */
class AppearanceStoreTest {

    @BeforeAll
    static void bootstrapVanilla() {
        VanillaRegistries.bootstrap();
    }

    @Test
    @DisplayName("only blocks drawn as a model can be restyled or worn")
    void whatCanBeRestyled() {
        assertTrue(AppearanceStates.canRestyle(Blocks.STONE.defaultBlockState()));
        assertTrue(AppearanceStates.canRestyle(Blocks.GLASS.defaultBlockState()));
        assertFalse(AppearanceStates.canRestyle(Blocks.AIR.defaultBlockState()));
        assertFalse(AppearanceStates.canRestyle(Blocks.WATER.defaultBlockState()), "fluids are not models");
        assertFalse(AppearanceStates.canRestyle(Blocks.CHEST.defaultBlockState()), "drawn by its block entity");
        assertFalse(AppearanceStates.canRestyle(Blocks.BARRIER.defaultBlockState()), "invisible");
        assertTrue(AppearanceStates.canWear(Blocks.OAK_PLANKS.defaultBlockState()));
        assertFalse(AppearanceStates.canWear(Blocks.LIGHT.defaultBlockState()));
        assertFalse(AppearanceStates.canWear(Blocks.CAVE_AIR.defaultBlockState()));
    }

    @Test
    @DisplayName("a worn look keeps the real block's shared properties: a log's axis, stairs' facing and half")
    void wornLookFollowsTheRealBlock() {
        BlockState realLog = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        BlockState drawn = AppearanceStates.merged(Blocks.BIRCH_LOG.defaultBlockState(), realLog);
        assertSame(Blocks.BIRCH_LOG, drawn.getBlock());
        assertEquals(Direction.Axis.X, drawn.getValue(RotatedPillarBlock.AXIS));

        BlockState realStairs = Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP);
        BlockState drawnStairs = AppearanceStates.merged(Blocks.STONE_BRICK_STAIRS.defaultBlockState(), realStairs);
        assertEquals(Direction.EAST, drawnStairs.getValue(StairBlock.FACING));
        assertEquals(Half.TOP, drawnStairs.getValue(StairBlock.HALF));

        // A block with no matching property wears the appearance as chosen.
        assertEquals(Blocks.GLASS.defaultBlockState(), AppearanceStates.merged(Blocks.GLASS.defaultBlockState(),
                realStairs));
        // A shared name whose value the appearance cannot take is left alone: a hopper faces DOWN, which a
        // horizontally facing block cannot.
        BlockState hopperDown = Blocks.HOPPER.defaultBlockState().setValue(BlockStateProperties.FACING_HOPPER,
                Direction.DOWN);
        BlockState furnace = AppearanceStates.merged(Blocks.FURNACE.defaultBlockState(), hopperDown);
        assertEquals(Blocks.FURNACE.defaultBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING),
                furnace.getValue(BlockStateProperties.HORIZONTAL_FACING));
    }

    @Test
    @DisplayName("a record describes only the block it was made for")
    void recordAppliesOnlyToItsBlock() {
        AppearanceEntry entry = new AppearanceEntry(Blocks.STONE, Blocks.GLASS.defaultBlockState());
        assertTrue(entry.appliesTo(Blocks.STONE.defaultBlockState()));
        assertFalse(entry.appliesTo(Blocks.DIRT.defaultBlockState()));
        assertFalse(entry.appliesTo(Blocks.AIR.defaultBlockState()));
    }

    @Test
    @DisplayName("a column's records are interned, reported as changed only when they change, and removable")
    void recordsChangeOnlyWhenTheyDiffer() {
        ChunkAppearances column = new ChunkAppearances();
        AppearanceEntry glass = new AppearanceEntry(Blocks.STONE, Blocks.GLASS.defaultBlockState());
        int key = ChunkAppearances.key(3, -40, 9);
        assertTrue(column.put(key, glass));
        assertFalse(column.put(key, new AppearanceEntry(Blocks.STONE, Blocks.GLASS.defaultBlockState())),
                "an equal record changes nothing");
        assertTrue(column.put(ChunkAppearances.key(4, -40, 9), new AppearanceEntry(Blocks.STONE,
                Blocks.GLASS.defaultBlockState())));
        assertSame(column.get(key), column.get(ChunkAppearances.key(4, -40, 9)), "one record for a whole wall");
        assertTrue(column.remove(key));
        assertFalse(column.remove(key));
        assertNull(column.get(key));
        assertEquals(1, column.size());
    }

    @Test
    @DisplayName("a column saves and reloads exactly, through the chunk attachment's codec")
    void saveRoundTrips() {
        ChunkAppearances column = sampleColumn();
        CompoundTag saved = column.toTag();
        ChunkAppearances reloaded = ChunkAppearances.fromTag(saved);
        assertEquals(contents(column), contents(reloaded));
        Tag encoded = ChunkAppearances.CODEC.encodeStart(NbtOps.INSTANCE, column).getOrThrow(false, error -> { });
        ChunkAppearances decoded = ChunkAppearances.CODEC.parse(NbtOps.INSTANCE, encoded)
                .getOrThrow(false, error -> { });
        assertEquals(contents(column), contents(decoded));
        assertTrue(ChunkAppearances.CODEC.encodeStart(JsonOps.INSTANCE, column).result().isPresent());
        assertEquals(2, saved.getList("palette", Tag.TAG_COMPOUND).size(), "one palette entry per distinct record");
    }

    @Test
    @DisplayName("a record whose block no longer exists is dropped on load, and the rest of the column survives")
    void unknownBlocksAreDroppedOnLoad() {
        CompoundTag saved = sampleColumn().toTag();
        ListTag palette = saved.getList("palette", Tag.TAG_COMPOUND);
        palette.getCompound(0).putString("original", "removed_mod:hull");
        CompoundTag missingAppearance = palette.getCompound(1).getCompound("appearance");
        missingAppearance.putString("Name", "removed_mod:panel");
        ChunkAppearances reloaded = ChunkAppearances.fromTag(saved);
        assertEquals(0, reloaded.size(), "both palette entries named a missing block");

        CompoundTag good = sampleColumn().toTag();
        good.getList("palette", Tag.TAG_COMPOUND).getCompound(0).putString("original", "removed_mod:hull");
        ChunkAppearances partial = ChunkAppearances.fromTag(good);
        assertTrue(partial.size() > 0 && partial.size() < sampleColumn().size());

        CompoundTag future = sampleColumn().toTag();
        future.putInt("v", ChunkAppearances.FORMAT + 1);
        assertEquals(0, ChunkAppearances.fromTag(future).size(), "an unknown format is not guessed at");
    }

    @Test
    @DisplayName("a snapshot replaces the client's column and a delta lists removals; both round-trip the wire")
    void payloadsCarryTheColumn() {
        ChunkAppearances column = sampleColumn();
        List<AppearanceChunkPayload> snapshot = AppearancePayloads.snapshot(5, -7, column);
        assertEquals(1, snapshot.size());
        AppearanceChunkPayload payload = new AppearanceChunkCodec()
                .decode(new AppearanceChunkCodec().encode(snapshot.get(0))).orElseThrow();
        assertTrue(payload.replace());
        Map<Integer, AppearanceEntry> told = new HashMap<>();
        for (int i = 0; i < payload.size(); i++) {
            int palette = payload.paletteRef(i) - 1;
            Block original = BuiltInRegistries.BLOCK.byId(payload.original(palette));
            BlockState appearance = Block.stateById(payload.appearance(palette));
            told.put(payload.cell(i), new AppearanceEntry(original, appearance));
        }
        assertEquals(contents(column), told);

        int gone = ChunkAppearances.key(0, 70, 0);
        List<AppearanceChunkPayload> delta = AppearancePayloads.delta(5, -7, new int[] {gone}, key -> null);
        assertFalse(delta.get(0).replace());
        assertEquals(0, delta.get(0).paletteRef(0), "a removal names no palette entry");
        for (ChunkAppearances empty : new ChunkAppearances[] {new ChunkAppearances(), null}) {
            List<AppearanceChunkPayload> clear = AppearancePayloads.snapshot(0, 0, empty);
            assertEquals(1, clear.size(), "a column with no record still clears what the client held");
            assertTrue(clear.get(0).replace());
            assertEquals(0, clear.get(0).size());
        }
    }

    @Test
    @DisplayName("a fully restyled column is split into payloads under the wire's cell cap, the first replacing")
    void largeColumnsAreSplit() {
        ChunkAppearances column = new ChunkAppearances();
        AppearanceEntry entry = new AppearanceEntry(Blocks.STONE, Blocks.GLASS.defaultBlockState());
        int count = AppearanceChunkPayload.MAX_CELLS * 2 + 5;
        for (int i = 0; i < count; i++) {
            column.put(ChunkCellKey.of(i & 15, i >> 8, (i >> 4) & 15), entry);
        }
        List<AppearanceChunkPayload> payloads = AppearancePayloads.snapshot(0, 0, column);
        assertEquals(3, payloads.size());
        assertTrue(payloads.get(0).replace());
        assertFalse(payloads.get(1).replace());
        assertFalse(payloads.get(2).replace());
        assertEquals(count, payloads.stream().mapToInt(AppearanceChunkPayload::size).sum());
        for (AppearanceChunkPayload payload : payloads) {
            assertTrue(new AppearanceChunkCodec().encode(payload).length <= AppearanceChunkCodec.MAX_BYTES);
        }
    }

    private static ChunkAppearances sampleColumn() {
        ChunkAppearances column = new ChunkAppearances();
        for (int y = -64; y < -60; y++) {
            column.put(ChunkAppearances.key(1, y, 2), new AppearanceEntry(Blocks.STONE,
                    Blocks.GLASS.defaultBlockState()));
        }
        column.put(ChunkAppearances.key(15, 300, 15), new AppearanceEntry(Blocks.OAK_LOG,
                Blocks.BIRCH_LOG.defaultBlockState()));
        return column;
    }

    private static Map<Integer, AppearanceEntry> contents(ChunkAppearances column) {
        Map<Integer, AppearanceEntry> map = new HashMap<>();
        column.forEach(map::put);
        return map;
    }
}
