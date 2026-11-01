package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

/**
 * Turns a column's records into the payloads that tell a client about them, never more than
 * {@link AppearanceChunkPayload#MAX_CELLS} cells or {@link AppearanceChunkPayload#MAX_PALETTE} palette entries in
 * one.
 */
public final class AppearancePayloads {

    private AppearancePayloads() {
    }

    /**
     * Everything a column holds, for a client that has just been sent the chunk. The first payload replaces what
     * the client held for it, so a column whose records all went while the player was away is cleared too; a column
     * with no record is sent one empty replacement.
     *
     * @param chunkX the column's x
     * @param chunkZ the column's z
     * @param appearances the column's records, or null when it has none
     * @return the payloads, at least one
     */
    public static List<AppearanceChunkPayload> snapshot(int chunkX, int chunkZ, ChunkAppearances appearances) {
        if (appearances == null || appearances.isEmpty()) {
            // An empty replacement still clears whatever the client held for the column.
            return List.of(new AppearanceChunkPayload(chunkX, chunkZ, true, new int[0], new int[0], new int[0],
                    new int[0]));
        }
        int[] keys = appearances.keys();
        return build(chunkX, chunkZ, true, keys, appearances::get);
    }

    /**
     * What changed in a column: each listed cell's record now, or its removal.
     *
     * @param chunkX the column's x
     * @param chunkZ the column's z
     * @param keys the cells that changed
     * @param current each cell's record now, null when it has none
     * @return the payloads
     */
    public static List<AppearanceChunkPayload> delta(int chunkX, int chunkZ, int[] keys,
            IntFunction<AppearanceEntry> current) {
        if (keys.length == 0) {
            return List.of();
        }
        return build(chunkX, chunkZ, false, keys, current);
    }

    private static List<AppearanceChunkPayload> build(int chunkX, int chunkZ, boolean replaceFirst, int[] keys,
            IntFunction<AppearanceEntry> current) {
        List<AppearanceChunkPayload> payloads = new ArrayList<>();
        Map<AppearanceEntry, Integer> palette = new HashMap<>();
        IntArrayList originals = new IntArrayList();
        IntArrayList appearances = new IntArrayList();
        IntArrayList cells = new IntArrayList();
        IntArrayList refs = new IntArrayList();
        for (int key : keys) {
            AppearanceEntry entry = current.apply(key);
            if (entry != null && !palette.containsKey(entry) && palette.size() >= AppearanceChunkPayload.MAX_PALETTE
                    || cells.size() >= AppearanceChunkPayload.MAX_CELLS) {
                payloads.add(payload(chunkX, chunkZ, replaceFirst && payloads.isEmpty(), originals, appearances,
                        cells, refs));
                palette.clear();
                originals.clear();
                appearances.clear();
                cells.clear();
                refs.clear();
            }
            int ref = 0;
            if (entry != null) {
                ref = 1 + palette.computeIfAbsent(entry, e -> {
                    originals.add(BuiltInRegistries.BLOCK.getId(e.original()));
                    appearances.add(Block.getId(e.appearance()));
                    return originals.size() - 1;
                });
            }
            cells.add(key);
            refs.add(ref);
        }
        payloads.add(payload(chunkX, chunkZ, replaceFirst && payloads.isEmpty(), originals, appearances, cells,
                refs));
        return payloads;
    }

    private static AppearanceChunkPayload payload(int chunkX, int chunkZ, boolean replace, IntArrayList originals,
            IntArrayList appearances, IntArrayList cells, IntArrayList refs) {
        return new AppearanceChunkPayload(chunkX, chunkZ, replace, originals.toIntArray(), appearances.toIntArray(),
                cells.toIntArray(), refs.toIntArray());
    }
}
