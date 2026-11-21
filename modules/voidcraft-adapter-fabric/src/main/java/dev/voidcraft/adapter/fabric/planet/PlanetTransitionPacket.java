package dev.voidcraft.adapter.fabric.planet;

import dev.voidcraft.contract.planet.PlanetTransitionCodec;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code voidcraft:planet_transition} (Issue #41, ADR-0169 D7): one crew-facing progress record, server to client,
 * sent only to the crossing ship's own crew. A client that has not registered the channel is simply not sent it.
 */
public final class PlanetTransitionPacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "planet_transition");
    private static final PlanetTransitionCodec CODEC = new PlanetTransitionCodec();

    private PlanetTransitionPacket() { }

    public static void write(FriendlyByteBuf buffer, Progress progress) {
        buffer.writeByteArray(CODEC.encode(progress));
    }

    public static Progress read(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > PlanetTransitionCodec.MAX_BYTES + 5) {
            throw new IllegalArgumentException("planet progress exceeds its budget");
        }
        Progress progress = CODEC.decode(buffer.readByteArray(PlanetTransitionCodec.MAX_BYTES));
        if (buffer.isReadable()) { throw new IllegalArgumentException("trailing planet progress bytes"); }
        return progress;
    }

    /** @return whether the player's client accepted the channel and was sent the record */
    public static boolean send(ServerPlayer player, Progress progress) {
        if (player == null || !ServerPlayNetworking.canSend(player, CHANNEL)) { return false; }
        var buffer = PacketByteBufs.create();
        try {
            write(buffer, progress);
        } catch (RuntimeException failure) {
            buffer.release();
            throw failure;
        }
        ServerPlayNetworking.send(player, CHANNEL, buffer);
        return true;
    }
}
