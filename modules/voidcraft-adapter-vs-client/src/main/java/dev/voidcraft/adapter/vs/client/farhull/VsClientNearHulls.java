package dev.voidcraft.adapter.vs.client.farhull;

import net.minecraft.world.level.Level;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Issue #999: how much of a ship the engine holds on this client, for the one answer of who draws her
 * ({@code FarHullOwnership}). Reads only: the ship's box in the shipyard and which of its chunk columns the client's
 * chunk cache has; nothing is requested or loaded.
 */
public final class VsClientNearHulls {
    /** Above this many columns, every n-th is counted, so a capital hull costs a bounded look. */
    static final int MAX_COLUMNS = 1_024;

    private VsClientNearHulls() {
    }

    /**
     * @param level the client level
     * @param shipId the engine's ship id
     * @return the share of her shipyard chunk columns this client has, 0 to 1; 0 when she is not loaded or has no box
     */
    public static double coverage(Level level, long shipId) {
        if (level == null) {
            return 0;
        }
        Ship ship = ValkyrienSkies.getShipById(level, shipId);
        if (ship == null || ship.getShipAABB() == null) {
            return 0;
        }
        org.joml.primitives.AABBic box = ship.getShipAABB();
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
