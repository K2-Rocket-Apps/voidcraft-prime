package dev.voidcraft.adapter.vs;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * ADR-0170: the one hull a planet crossing holds still. A crossing counts her blocks before her native move and again
 * after it, and a difference means the world can no longer be trusted, so it closes the world. One snow layer, one
 * crop's growth or one player's block in that second or two was such a difference.
 *
 * <p>So from her fence until she is handed back, her chunks do not tick (weather, growth, falling sand, hoppers,
 * pistons: all of it waits and goes on afterwards) and no block of hers can be set. Every other ship and all of the
 * world are untouched, and with no crossing under way each question costs one field read.
 *
 * <p>A hull whose blocks never stop changing (a lamp on a redstone clock, a conduit that glows) could never be counted
 * before her fence either. She is kept still for that count, which asks less: her chunks do not tick and what only
 * shows her state waits, while players, damage and repairs still change her blocks and have her counted again.
 *
 * <p>Set and cleared on the server thread by {@link VsShipTransfer}.
 */
public final class VsCrossingHold {

    private record Held(MinecraftServer server, long engineShipId, boolean whole) {
    }

    /** Null when no crossing is under way, which is nearly always. */
    private static volatile Held held;
    /** Whether the block being set only shows what the simulation already decided. */
    private static final ThreadLocal<Boolean> SHOWING = ThreadLocal.withInitial(() -> false);

    private VsCrossingHold() {
    }

    static void still(MinecraftServer server, long engineShipId) {
        held = new Held(server, engineShipId, false);
    }

    static void begin(MinecraftServer server, long engineShipId) {
        held = new Held(server, engineShipId, true);
    }

    static void showing(Runnable change) {
        boolean outer = SHOWING.get();
        SHOWING.set(true);
        try {
            change.run();
        } finally {
            SHOWING.set(outer);
        }
    }

    static void end(MinecraftServer server) {
        Held now = held;
        if (now != null && now.server() == server) {
            held = null;
        }
    }

    /**
     * @param level any level
     * @param position a block in it
     * @return whether that block may not be set now, because a crossing holds the hull it is part of
     */
    public static boolean holds(Level level, BlockPos position) {
        Held now = held;
        return now != null && (now.whole() || SHOWING.get())
                && holds(level, position.getX() >> 4, position.getZ() >> 4);
    }

    /**
     * @param level any level
     * @param chunk a chunk in it, as {@link ChunkPos#toLong()}
     * @return whether that chunk is part of a hull a crossing holds still
     */
    public static boolean holds(Level level, long chunk) {
        return held != null && holds(level, ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
    }

    private static boolean holds(Level level, int chunkX, int chunkZ) {
        Held now = held;
        if (now == null || !(level instanceof ServerLevel server) || server.getServer() != now.server()
                || !server.getServer().isSameThread()) {
            return false;
        }
        Ship ship = ValkyrienSkies.api().getShipManagingChunk(level, chunkX, chunkZ);
        return ship != null && ship.getId() == now.engineShipId();
    }
}
