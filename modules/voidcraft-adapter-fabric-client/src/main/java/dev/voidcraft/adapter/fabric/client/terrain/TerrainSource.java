package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.terrain.TerrainLodMesh;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.util.Map;

/**
 * Where the distant-terrain pass gets its ground (Issue #1002): this world's own save and generator in singleplayer
 * ({@link LocalTerrainSource}), or the server's pages on a server ({@link RemoteTerrainSource}). The pass asks the
 * same questions of both; {@link #mesh} runs on the pass's worker, every other method on the client thread.
 */
interface TerrainSource {

    /** One built tile. */
    record MeshResult(TerrainLodMesh mesh, long savedRevision, long workNs) { }

    /** @return whether there is ground to draw now; a remote source waits for the server's answer */
    default boolean drawable() {
        return true;
    }

    /** @return the sea level of the dimension */
    int seaLevel();

    /** Sets the share of a worker's time sampling may take. */
    void setDuty(int percent);

    /** Builds one tile; on the worker. */
    MeshResult mesh(Tile tile, boolean speculative);

    /**
     * @return whether everything a tile needs has arrived; a source that must fetch asks for it here, and reports its
     *     arrival through {@link #changesAfter}
     */
    default boolean ready(Tile tile) {
        return true;
    }

    /** @return the tiles whose saved revision moved on; on the worker */
    Map<Tile, Long> changedSavedRegions(Map<Tile, Long> previous);

    /** Records the widest radius drawn, for statistics. */
    void visible(float radius);

    /** @return the counters, for the log */
    String statistics();

    /** Says where the view is, chunks. */
    void interest(int x, int z, int radius);

    /** Forgets where the view is. */
    void clearInterest();

    /** @return whether work ahead of the view is allowed now */
    boolean prefetchAllowed();

    /** @return the chunks whose surface changed since a sequence */
    IntegratedTerrainSnapshot.Changes changesAfter(long sequence);

    /** @return the current sequence */
    long sequence();

    /** Called once a client tick on the client thread. */
    default void tick() {
    }

    /** Releases what it holds; the pass is done with it. */
    default void close() {
    }
}
