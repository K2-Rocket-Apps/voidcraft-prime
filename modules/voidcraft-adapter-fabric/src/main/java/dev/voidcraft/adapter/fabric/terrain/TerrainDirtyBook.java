package dev.voidcraft.adapter.fabric.terrain;

import dev.voidcraft.contract.terrain.TerrainPageWire;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Issue #1002: the chunks whose surface changed since the served pages were last checked, by dimension. Up to a cap
 * the chunks are named exactly; one more and the dimension is marked changed everywhere and its list let go, so the
 * book stays bounded and no change is ever lost: the service then forgets every page of that dimension. The server
 * thread's.
 */
final class TerrainDirtyBook {

    /**
     * What changed in one dimension.
     *
     * @param chunks the chunks, packed as {@code ChunkPos.asLong}; empty when {@code everything}
     * @param everything whether more changed than the book names, so every page of the dimension is stale
     */
    record Changes(Set<Long> chunks, boolean everything) { }

    private final int maxChunks;
    private final Map<String, Set<Long>> chunks = new HashMap<>();
    private final Set<String> everything = new HashSet<>();

    /** @param maxChunks the most chunks named a dimension before it is marked changed everywhere */
    TerrainDirtyBook(int maxChunks) {
        this.maxChunks = maxChunks;
    }

    /**
     * @param dimension the dimension's id
     * @param chunk the chunk, packed as {@code ChunkPos.asLong}
     */
    void changed(String dimension, long chunk) {
        if (everything.contains(dimension)) {
            return;
        }
        Set<Long> named = chunks.computeIfAbsent(dimension, ignored -> new HashSet<>());
        if (named.contains(chunk)) {
            return;
        }
        if (named.size() >= maxChunks) {
            chunks.remove(dimension);
            everything.add(dimension);
            return;
        }
        named.add(chunk);
    }

    /** @return whether nothing changed since the last drain */
    boolean isEmpty() {
        return chunks.isEmpty() && everything.isEmpty();
    }

    /** @return what changed since the last drain, by dimension; the book is empty after */
    Map<String, Changes> drain() {
        Map<String, Changes> drained = new HashMap<>();
        chunks.forEach((dimension, named) -> drained.put(dimension, new Changes(Set.copyOf(named), false)));
        everything.forEach(dimension -> drained.put(dimension, new Changes(Set.of(), true)));
        chunks.clear();
        everything.clear();
        return drained;
    }

    /**
     * @param changed chunks, packed as {@code ChunkPos.asLong}
     * @return every page, at every level, that samples one of them: its own, and the one before it when the chunk is
     *     on a page's west or north edge, which is also that page's last sample row
     */
    static Set<TerrainPageWire.PageKey> stalePages(Set<Long> changed) {
        Set<TerrainPageWire.PageKey> stale = new HashSet<>();
        for (long chunk : changed) {
            int blockX = ((int) chunk) << 4;
            int blockZ = ((int) (chunk >>> 32)) << 4;
            for (int level = 0; level < 3; level++) {
                for (int dx = -1; dx <= 0; dx++) {
                    for (int dz = -1; dz <= 0; dz++) {
                        stale.add(TerrainPageWire.PageKey.containing(blockX + dx * 16, blockZ + dz * 16, level));
                    }
                }
            }
        }
        return stale;
    }
}
