package dev.voidcraft.adapter.fabric.appearance;

import com.mojang.serialization.Codec;
import dev.voidcraft.model.appearance.ChunkCellKey;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Every restyled cell of one chunk column, stored with the chunk itself.
 *
 * <p>A chunk with no restyled cell has no instance at all, so the feature costs a chunk nothing until a player
 * uses the tool on it. The records are interned, so a wall restyled as one block holds one record however many
 * cells it covers, and the save format is a palette and a flat int array.
 *
 * <p>Server thread only; the client holds its own immutable copies.
 */
public final class ChunkAppearances {

    /** The save format's version. */
    public static final int FORMAT = 1;

    /** Persists a column's appearances inside its chunk's own save data. */
    public static final Codec<ChunkAppearances> CODEC = CompoundTag.CODEC.xmap(ChunkAppearances::fromTag,
            ChunkAppearances::toTag);

    private final Int2ObjectOpenHashMap<AppearanceEntry> cells = new Int2ObjectOpenHashMap<>();
    private final Map<AppearanceEntry, AppearanceEntry> interned = new HashMap<>();

    /**
     * @param key a {@link ChunkCellKey} key
     * @return the cell's record, or null when it is drawn as itself
     */
    public AppearanceEntry get(int key) {
        return cells.get(key);
    }

    /**
     * @param key a {@link ChunkCellKey} key
     * @param entry the cell's new record
     * @return true when this changed the cell
     */
    public boolean put(int key, AppearanceEntry entry) {
        Objects.requireNonNull(entry, "entry");
        AppearanceEntry shared = interned.computeIfAbsent(entry, e -> e);
        AppearanceEntry previous = cells.put(key, shared);
        return !shared.equals(previous);
    }

    /**
     * @param key a {@link ChunkCellKey} key
     * @return true when the cell had a record
     */
    public boolean remove(int key) {
        boolean removed = cells.remove(key) != null;
        if (removed && cells.isEmpty()) {
            interned.clear();
        } else if (removed && interned.size() > 64 && interned.size() > cells.size()) {
            // Keep only the records still in use, so the column does not hold every look it ever wore.
            interned.clear();
            for (AppearanceEntry entry : cells.values()) {
                interned.putIfAbsent(entry, entry);
            }
        }
        return removed;
    }

    /** @return how many cells are restyled */
    public int size() {
        return cells.size();
    }

    /** @return whether no cell is restyled */
    public boolean isEmpty() {
        return cells.isEmpty();
    }

    /**
     * @param visitor told each cell's key and record
     */
    public void forEach(BiConsumer<Integer, AppearanceEntry> visitor) {
        for (Int2ObjectMap.Entry<AppearanceEntry> entry : cells.int2ObjectEntrySet()) {
            visitor.accept(entry.getIntKey(), entry.getValue());
        }
    }

    /** @return the keys of every restyled cell, in no particular order */
    public int[] keys() {
        return cells.keySet().toIntArray();
    }

    /**
     * Writes the column's records.
     *
     * @return {@code {v: 1, palette: [{original, appearance}], cells: [key, index, ...]}}
     */
    public CompoundTag toTag() {
        List<AppearanceEntry> palette = new ArrayList<>();
        Map<AppearanceEntry, Integer> index = new HashMap<>();
        int[] packed = new int[cells.size() * 2];
        int at = 0;
        for (Int2ObjectMap.Entry<AppearanceEntry> entry : cells.int2ObjectEntrySet()) {
            int paletteIndex = index.computeIfAbsent(entry.getValue(), e -> {
                palette.add(e);
                return palette.size() - 1;
            });
            packed[at++] = entry.getIntKey();
            packed[at++] = paletteIndex;
        }
        ListTag paletteTag = new ListTag();
        for (AppearanceEntry entry : palette) {
            CompoundTag tag = new CompoundTag();
            tag.putString("original", BuiltInRegistries.BLOCK.getKey(entry.original()).toString());
            tag.put("appearance", NbtUtils.writeBlockState(entry.appearance()));
            paletteTag.add(tag);
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt("v", FORMAT);
        tag.put("palette", paletteTag);
        tag.put("cells", new IntArrayTag(packed));
        return tag;
    }

    /**
     * Reads a column's records, leniently: a record whose original or appearance block is no longer registered
     * (a mod was removed) is dropped on its own, and the rest of the column keeps its look.
     *
     * @param tag what {@link #toTag()} wrote
     * @return the column's records
     */
    public static ChunkAppearances fromTag(CompoundTag tag) {
        ChunkAppearances result = new ChunkAppearances();
        if (tag.getInt("v") != FORMAT) {
            return result;
        }
        ListTag paletteTag = tag.getList("palette", Tag.TAG_COMPOUND);
        AppearanceEntry[] palette = new AppearanceEntry[paletteTag.size()];
        for (int i = 0; i < paletteTag.size(); i++) {
            palette[i] = readEntry(paletteTag.getCompound(i));
        }
        int[] packed = tag.getIntArray("cells");
        for (int i = 0; i + 1 < packed.length; i += 2) {
            int paletteIndex = packed[i + 1];
            if (paletteIndex >= 0 && paletteIndex < palette.length && palette[paletteIndex] != null) {
                result.put(packed[i], palette[paletteIndex]);
            }
        }
        return result;
    }

    private static AppearanceEntry readEntry(CompoundTag tag) {
        ResourceLocation originalId = ResourceLocation.tryParse(tag.getString("original"));
        if (originalId == null || !BuiltInRegistries.BLOCK.containsKey(originalId)) {
            return null;
        }
        Block original = BuiltInRegistries.BLOCK.get(originalId);
        BlockState appearance = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),
                tag.getCompound("appearance"));
        if (original == Blocks.AIR || !AppearanceStates.canWear(appearance)) {
            return null;
        }
        return new AppearanceEntry(original, appearance);
    }

    /**
     * @param x a block x
     * @param y a block y
     * @param z a block z
     * @return the {@link ChunkCellKey} key of that block inside its column
     */
    public static int key(int x, int y, int z) {
        return ChunkCellKey.of(x, y, z);
    }
}
