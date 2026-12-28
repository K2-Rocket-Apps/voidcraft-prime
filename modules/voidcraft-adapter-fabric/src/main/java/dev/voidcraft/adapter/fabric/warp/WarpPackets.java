package dev.voidcraft.adapter.fabric.warp;

import dev.voidcraft.contract.warp.WarpCodec;
import dev.voidcraft.model.warp.Warp;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The warp drive's two server-to-client channels (Issue #43, ADR-0171 D8). {@code voidcraft:warp_state} carries one
 * ship's progress to her own crew and nobody else; {@code voidcraft:warp_event} carries a departure, arrival or
 * drop-out to the observers near it. A client that has not registered a channel is simply not sent it.
 */
public final class WarpPackets {

    /** One ship's progress, to her crew. */
    public static final ResourceLocation STATE = new ResourceLocation("voidcraft", "warp_state");
    /** A warp event, to observers near it. */
    public static final ResourceLocation EVENT = new ResourceLocation("voidcraft", "warp_event");

    private static final WarpCodec CODEC = new WarpCodec();

    private WarpPackets() {
    }

    /**
     * Sends one player these chunks again, whole. Only chunks that are loaded are sent; none is loaded for it.
     *
     * @param player who is sent them
     * @param level the level they are in
     * @param chunks which chunks
     * @return how many were sent
     */
    public static int sendChunks(ServerPlayer player, ServerLevel level, Iterable<ChunkPos> chunks) {
        int sent = 0;
        for (ChunkPos at : chunks) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(at.x, at.z);
            if (chunk != null) {
                player.trackChunk(at,
                        new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
                sent++;
            }
        }
        return sent;
    }

    /** Writes a crew record. */
    public static void write(FriendlyByteBuf buffer, Warp.Progress progress) {
        buffer.writeByteArray(CODEC.encode(progress));
    }

    /** Reads a crew record, strictly. */
    public static Warp.Progress readState(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > WarpCodec.MAX_STATE_BYTES + 5) {
            throw new IllegalArgumentException("warp progress exceeds its budget");
        }
        Warp.Progress progress = CODEC.decodeState(buffer.readByteArray(WarpCodec.MAX_STATE_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp progress bytes");
        }
        return progress;
    }

    /** Writes an event. */
    public static void write(FriendlyByteBuf buffer, Warp.Event event) {
        buffer.writeByteArray(CODEC.encode(event));
    }

    /** Reads an event, strictly. */
    public static Warp.Event readEvent(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > WarpCodec.EVENT_BYTES + 5) {
            throw new IllegalArgumentException("warp event exceeds its budget");
        }
        Warp.Event event = CODEC.decodeEvent(buffer.readByteArray(WarpCodec.EVENT_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp event bytes");
        }
        return event;
    }

    /** @return whether the player's client accepted the channel and was sent the record */
    public static boolean send(ServerPlayer player, Warp.Progress progress) {
        if (player == null || !ServerPlayNetworking.canSend(player, STATE)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, progress);
        ServerPlayNetworking.send(player, STATE, buffer);
        return true;
    }

    /** @return whether the player's client accepted the channel and was sent the event */
    public static boolean send(ServerPlayer player, Warp.Event event) {
        if (player == null || !ServerPlayNetworking.canSend(player, EVENT)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, event);
        ServerPlayNetworking.send(player, EVENT, buffer);
        return true;
    }
}
