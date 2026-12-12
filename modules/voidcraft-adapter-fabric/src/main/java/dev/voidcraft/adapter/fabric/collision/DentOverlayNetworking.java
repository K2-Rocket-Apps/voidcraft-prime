package dev.voidcraft.adapter.fabric.collision;

import dev.voidcraft.model.space.BlockCell;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.server.level.ServerPlayer;

/** Sends the vanilla block-crack overlay for a ship-local cell. */
public final class DentOverlayNetworking {
    private DentOverlayNetworking() {
    }

    public static void send(ServerPlayer player, int breakerId, BlockCell cell, int progress) {
        player.connection.send(new ClientboundBlockDestructionPacket(breakerId,
                new BlockPos(cell.x(), cell.y(), cell.z()), progress));
    }
}
