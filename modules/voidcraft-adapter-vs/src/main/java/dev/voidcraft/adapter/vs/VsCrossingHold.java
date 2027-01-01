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
 * <p>Set and cleared on the server thread by {@link VsShipTransfer}.
 */
public final class VsCrossingHold {

    private record Held(MinecraftServer server, long engineShipId) {
    }

    /** Null when no crossing is under way, which is nearly always. */
    private static volatile Held held;

    private VsCrossingHold() {
    }

    static void begin(MinecraftServer server, long engineShipId) {
        held = new Held(server, engineShipId);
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
     * @return whether that block is part of a hull a crossing holds still
     */
    public static boolean holds(Level level, BlockPos position) {
        return held != null && holds(level, position.getX() >> 4, position.getZ() >> 4);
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
