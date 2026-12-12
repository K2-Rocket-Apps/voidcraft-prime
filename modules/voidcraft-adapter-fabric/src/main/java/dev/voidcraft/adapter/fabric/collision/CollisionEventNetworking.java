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
    /** Issue #684 (E2): one crash's jolt, to the one player it reached ({@code CrewJoltWire}). */
    public static final ResourceLocation JOLT = new ResourceLocation("voidcraft", "crew_jolt");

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

    /**
     * @param player the player the crash reached
     * @param bytes one encoded jolt
     * @return whether it was sent: false when their client does not listen on the channel
     */
    public static boolean sendJolt(ServerPlayer player, byte[] bytes) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(bytes, "bytes");
        if (!ServerPlayNetworking.canSend(player, JOLT)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, JOLT, buf);
        return true;
    }
}
