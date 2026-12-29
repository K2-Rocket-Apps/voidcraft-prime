package dev.voidcraft.adapter.vs.client.farhull;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.api.util.functions.IntBinaryConsumer;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Issue #999: how much of a ship the engine holds on this client, for the one answer of who draws her
 * ({@code FarHullOwnership}). Reads only: the ship's active chunk columns (or, while she has none, her box in the
 * shipyard) and which of them the client's chunk cache has; nothing is requested or loaded.
 *
 * <p><b>Why the active set and not the box.</b> Valkyrien Skies 2.4.11 adds a chunk column to a ship's active set when
 * a block that is not air is set in it ({@code ShipDataCommon.onSetBlock} adds the column and its four neighbours) and
 * never takes one out, so a column whose last block goes stays in it. The client is given the set whole in the ship's
 * create packet and every change as a patch to her ship data (ADR-0146); its renderer draws only the columns in it
 * ({@code MixinLevelRendererVanilla.vs$addShipVisibleChunks}), and the server saves no other chunk of hers
 * ({@code MixinChunkMap.preSave}). A column of her box with no block in it or beside it is in no set and never comes:
 * the USS Cosco has blocks in 400 of her box's 594 columns, so counted by her box she
 * could never reach {@code FarHullOwnership.NEAR_COVERAGE}, and stayed the coarse far hull beside the player.
 */
public final class VsClientNearHulls {
    /** Above this many columns, every n-th is counted, so a capital hull costs a bounded look. */
    static final int MAX_COLUMNS = 1_024;

    private VsClientNearHulls() {
    }

    /**
     * Asked every tick for every hull held, so it allocates nothing of note: a small tally and the look's lambda.
     *
     * @param level the client level
     * @param shipId the engine's ship id
     * @return the share of her active chunk columns this client has, 0 to 1; while her active set is empty or missing,
     *     the share of her box's columns, as before; 0 when she is not loaded or has neither
     */
    public static double coverage(Level level, long shipId) {
        if (level == null) {
            return 0;
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (ship == null) {
            return 0;
        }
        IShipActiveChunksSet active = ship.getActiveChunksSet();
        if (active != null && active.getSize() > 0) {
            double share = activeShare(active.getSize(), active::forEach,
                    (x, z) -> level.getChunkSource().hasChunk(x, z));
            if (!Double.isNaN(share)) {
                return share;
            }
        }
        org.joml.primitives.AABBic box = ship.getShipAABB();
        if (box == null) {
            return 0;
        }
        int[] columns = columns(box.minX(), box.maxX(), box.minZ(), box.maxZ());
        if (columns == null) {
            return 0;
        }
        return share(columns[0], columns[1], columns[2], columns[3], (x, z) -> level.getChunkSource().hasChunk(x, z));
    }

    /**
     * The chunk columns a ship's box covers. The engine's ship box is in shipyard blocks with its maximum exclusive
     * (as {@code VsShipAdapter.dormantHulls} reads it too), so its last block is {@code max - 1}.
     *
     * @return {@code {minChunkX, maxChunkX, minChunkZ, maxChunkZ}}, inclusive, or null for an empty box
     */
    static int[] columns(int minX, int maxX, int minZ, int maxZ) {
        if (maxX <= minX || maxZ <= minZ) {
            return null;
        }
        return new int[] {minX >> 4, (maxX - 1) >> 4, minZ >> 4, (maxZ - 1) >> 4};
    }

    /**
     * Her active chunk columns, for the warp's model of her (about once in three seconds).
     *
     * @param level the client level
     * @param shipId the engine's ship id
     * @return a new set of her own, each column as {@link ChunkPos#asLong(int, int)}; empty when she is not here or her
     *     active set is not
     */
    public static LongSet activeColumns(Level level, long shipId) {
        Ship ship = level == null ? null : ValkyrienSkies.getShipById(level, shipId);
        IShipActiveChunksSet active = ship == null ? null : ship.getActiveChunksSet();
        if (active == null) {
            return new LongOpenHashSet();
        }
        return columnsOf(active.getSize(), active::forEach);
    }

    /** Walks a set of chunk columns, as {@link IShipActiveChunksSet#forEach} does. */
    @FunctionalInterface
    interface Walk {
        void each(IntBinaryConsumer visit);
    }

    /** @return the columns walked, as {@link ChunkPos#asLong(int, int)}, in a new set */
    static LongSet columnsOf(int size, Walk walk) {
        LongOpenHashSet out = new LongOpenHashSet(Math.max(size, 0));
        walk.each((x, z) -> out.add(ChunkPos.asLong(x, z)));
        return out;
    }

    /**
     * @param size how many columns the walk visits
     * @return the share of the walked columns that are held, looking at no more than {@link #MAX_COLUMNS} of them
     *     (every n-th in the walk's order, which for the engine's hash set is spread over the ship); NaN when none
     *     was looked at
     */
    static double activeShare(int size, Walk walk, Columns columns) {
        if (size <= 0) {
            return Double.NaN;
        }
        Tally tally = new Tally(columns, (size + MAX_COLUMNS - 1) / MAX_COLUMNS);
        walk.each(tally);
        return tally.seen == 0 ? Double.NaN : (double) tally.held / tally.seen;
    }

    /** Counts the held columns among every {@code stride}-th one visited. */
    private static final class Tally implements IntBinaryConsumer {
        private final Columns columns;
        private final int stride;
        private int index;
        private int seen;
        private int held;

        Tally(Columns columns, int stride) {
            this.columns = columns;
            this.stride = Math.max(1, stride);
        }

        @Override
        public void accept(int x, int z) {
            if (index++ % stride != 0 || seen >= MAX_COLUMNS) {
                return;
            }
            seen++;
            if (columns.has(x, z)) {
                held++;
            }
        }
    }

    /** Whether the client holds one chunk column. */
    @FunctionalInterface
    interface Columns {
        boolean has(int x, int z);
    }

    /** @return the share of the columns in the inclusive box that are held, sampling evenly over a large box */
    static double share(int minX, int maxX, int minZ, int maxZ, Columns columns) {
        long count = (long) (maxX - minX + 1) * (maxZ - minZ + 1);
        int stride = (int) Math.max(1, Math.ceil(Math.sqrt((double) count / MAX_COLUMNS)));
        int seen = 0;
        int held = 0;
        for (int x = minX; x <= maxX; x += stride) {
            for (int z = minZ; z <= maxZ; z += stride) {
                seen++;
                if (columns.has(x, z)) {
                    held++;
                }
            }
        }
        return seen == 0 ? 0 : (double) held / seen;
    }

    /**
     * @param level the client level
     * @param shipId the engine's ship id
     * @return whether the engine holds her on this client at all
     */
    public static boolean loaded(Level level, long shipId) {
        return level != null && ValkyrienSkies.getShipById(level, shipId) != null;
    }
}
