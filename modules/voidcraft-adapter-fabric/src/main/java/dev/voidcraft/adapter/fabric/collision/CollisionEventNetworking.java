package dev.voidcraft.adapter.fabric.collision;

import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #683 (E1): the {@code voidcraft:collision_event} channel, server to client only. The payload is
 * {@link dev.voidcraft.contract.collision.CollisionEventWire}'s batch as one byte array.
 */
public final class CollisionEventNetworking {
    /** The channel. */
    public static final ResourceLocation EVENT = new ResourceLocation("voidcraft", "collision_event");

    private CollisionEventNetworking() {
    }

    /**
     * @param player the player
     * @param bytes one encoded batch
     * @return whether it was sent: false when their client does not listen on the channel
     */
    public static boolean send(ServerPlayer player, byte[] bytes) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(bytes, "bytes");
        if (!ServerPlayNetworking.canSend(player, EVENT)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, EVENT, buf);
        return true;
    }
}
