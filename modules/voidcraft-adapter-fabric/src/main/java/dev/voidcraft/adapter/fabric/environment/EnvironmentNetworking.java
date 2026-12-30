package dev.voidcraft.adapter.fabric.environment;

import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #1055: the environment's two presentation channels, server to client only. Each payload is one
 * {@code dev.voidcraft.contract.environment.EnvironmentLookWire} byte array.
 */
public final class EnvironmentNetworking {

    /** How hot each face of nearby ships is, their re-entry sheath and their scorched plating. */
    public static final ResourceLocation LOOK = new ResourceLocation("voidcraft", "environment_look");

    /** The dose rate and the flare reaching one player, sent only to them. */
    public static final ResourceLocation CREW = new ResourceLocation("voidcraft", "environment_crew");

    private EnvironmentNetworking() {
    }

    /**
     * @param player the player
     * @param bytes one encoded look packet
     * @return whether it was sent: false when their client does not listen on the channel
     */
    public static boolean sendLook(ServerPlayer player, byte[] bytes) {
        return send(player, LOOK, bytes);
    }

    /**
     * @param player the player the crew look is about
     * @param bytes one encoded crew packet
     * @return whether it was sent
     */
    public static boolean sendCrew(ServerPlayer player, byte[] bytes) {
        return send(player, CREW, bytes);
    }

    private static boolean send(ServerPlayer player, ResourceLocation channel, byte[] bytes) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(bytes, "bytes");
        if (!ServerPlayNetworking.canSend(player, channel)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, channel, buf);
        return true;
    }
}
