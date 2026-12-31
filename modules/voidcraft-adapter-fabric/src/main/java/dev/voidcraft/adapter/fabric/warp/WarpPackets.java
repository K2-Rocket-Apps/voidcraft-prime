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
    /** The group the ship a crew is aboard goes to warp in, to her crew (the owner's order of 2026-12-29). */
    public static final ResourceLocation GROUP = new ResourceLocation("voidcraft", "warp_group");
    /** ADR-0186: what a crew's own warp scanner reads, built for each player (their stealth rule included). */
    public static final ResourceLocation SCAN = new ResourceLocation("voidcraft", "warp_scan");
    /** ADR-0187: a break-in's cues, to the crews of the chaser and of the bubble she breaks into. */
    public static final ResourceLocation BREACH = new ResourceLocation("voidcraft", "warp_breach");
    /** ADR-0187 C9: the Helm chase page, built for each crew from their own scanner and pursuit. */
    public static final ResourceLocation CHASE = new ResourceLocation("voidcraft", "warp_chase");
    /** ADR-0193: what a crew's charting instruments have read ahead of her in warp, from the charts only. */
    public static final ResourceLocation SURVEY = new ResourceLocation("voidcraft", "warp_survey");

    private static final dev.voidcraft.contract.warp.WarpChaseCodec CHASE_CODEC =
            new dev.voidcraft.contract.warp.WarpChaseCodec();
    private static final dev.voidcraft.contract.warp.WarpScanCodec SCAN_CODEC =
            new dev.voidcraft.contract.warp.WarpScanCodec();
    private static final dev.voidcraft.contract.warp.WarpSurveyCodec SURVEY_CODEC =
            new dev.voidcraft.contract.warp.WarpSurveyCodec();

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

    /**
     * What a crew are told, and of which ship: trips are numbered ship by ship.
     *
     * @param ship the ship, by the engine id the client knows her by
     * @param progress her drive
     * @param released whether this ship's warp is no longer this player's at all: they have left her, or she is gone.
     *     Whatever of her warp they were shown ends, silently; nothing else is read from the record
     */
    public record CrewRecord(long ship, Warp.Progress progress, boolean released) {
    }

    /** Writes a crew record. */
    public static void write(FriendlyByteBuf buffer, long ship, Warp.Progress progress, boolean released) {
        buffer.writeLong(ship);
        buffer.writeBoolean(released);
        buffer.writeByteArray(CODEC.encode(progress));
    }

    /** Reads a crew record, strictly. */
    public static CrewRecord readState(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > WarpCodec.MAX_STATE_BYTES + 5 + Long.BYTES + 1) {
            throw new IllegalArgumentException("warp progress exceeds its budget");
        }
        long ship = buffer.readLong();
        boolean released = buffer.readBoolean();
        Warp.Progress progress = CODEC.decodeState(buffer.readByteArray(WarpCodec.MAX_STATE_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp progress bytes");
        }
        return new CrewRecord(ship, progress, released);
    }

    /** Writes a warp scanner picture. */
    public static void write(FriendlyByteBuf buffer, byte[] picture) {
        buffer.writeByteArray(picture);
    }

    /** Reads a warp scanner picture, strictly. */
    public static dev.voidcraft.contract.warp.WarpScanProjection readScan(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > dev.voidcraft.contract.warp.WarpScanCodec.MAX_BYTES + 5) {
            throw new IllegalArgumentException("warp scan picture exceeds its budget");
        }
        var picture = SCAN_CODEC.decode(buffer.readByteArray(dev.voidcraft.contract.warp.WarpScanCodec.MAX_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp scan bytes");
        }
        return picture;
    }

    /**
     * Sends one player their warp scanner picture, already encoded for them.
     *
     * @param player who
     * @param picture the picture's bytes
     * @return whether the player's client accepted the channel and was sent it
     */
    public static boolean sendScan(ServerPlayer player, byte[] picture) {
        if (player == null || !ServerPlayNetworking.canSend(player, SCAN)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, picture);
        ServerPlayNetworking.send(player, SCAN, buffer);
        return true;
    }

    /** Reads a survey-ahead picture, strictly. */
    public static dev.voidcraft.contract.warp.WarpSurveyProjection readSurvey(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > dev.voidcraft.contract.warp.WarpSurveyCodec.MAX_BYTES + 5) {
            throw new IllegalArgumentException("warp survey picture exceeds its budget");
        }
        var picture = SURVEY_CODEC.decode(
                buffer.readByteArray(dev.voidcraft.contract.warp.WarpSurveyCodec.MAX_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp survey bytes");
        }
        return picture;
    }

    /**
     * Sends one player their crew's survey-ahead picture, already encoded.
     *
     * @param player who
     * @param picture the picture's bytes
     * @return whether the player's client accepted the channel and was sent it
     */
    public static boolean sendSurvey(ServerPlayer player, byte[] picture) {
        if (player == null || !ServerPlayNetworking.canSend(player, SURVEY)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, picture);
        ServerPlayNetworking.send(player, SURVEY, buffer);
        return true;
    }

    /** Reads a Helm chase page, strictly. */
    public static dev.voidcraft.contract.warp.WarpChaseProjection readChase(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > dev.voidcraft.contract.warp.WarpChaseCodec.MAX_BYTES + 5) {
            throw new IllegalArgumentException("warp chase page exceeds its budget");
        }
        var page = CHASE_CODEC.decode(buffer.readByteArray(dev.voidcraft.contract.warp.WarpChaseCodec.MAX_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp chase bytes");
        }
        return page;
    }

    /**
     * Sends one player their crew's Helm chase page, already encoded.
     *
     * @param player who
     * @param page the page's bytes
     * @return whether the player's client accepted the channel and was sent it
     */
    public static boolean sendChase(ServerPlayer player, byte[] page) {
        if (player == null || !ServerPlayNetworking.canSend(player, CHASE)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        buffer.writeByteArray(page);
        ServerPlayNetworking.send(player, CHASE, buffer);
        return true;
    }

    /** Writes a group record. */
    public static void write(FriendlyByteBuf buffer, Warp.Group group) {
        buffer.writeByteArray(CODEC.encode(group));
    }

    /** Reads a group record, strictly. */
    public static Warp.Group readGroup(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > WarpCodec.MAX_GROUP_BYTES + 5) {
            throw new IllegalArgumentException("warp group exceeds its budget");
        }
        Warp.Group group = CODEC.decodeGroup(buffer.readByteArray(WarpCodec.MAX_GROUP_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp group bytes");
        }
        return group;
    }

    /** @return whether the player's client accepted the channel and was sent the group */
    public static boolean send(ServerPlayer player, Warp.Group group) {
        if (player == null || !ServerPlayNetworking.canSend(player, GROUP)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, group);
        ServerPlayNetworking.send(player, GROUP, buffer);
        return true;
    }

    /** Writes a breach cue. */
    public static void write(FriendlyByteBuf buffer, Warp.Breach cue) {
        buffer.writeByteArray(CODEC.encode(cue));
    }

    /** Reads a breach cue, strictly. */
    public static Warp.Breach readBreach(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > WarpCodec.BREACH_BYTES + 5) {
            throw new IllegalArgumentException("warp breach cue exceeds its budget");
        }
        Warp.Breach cue = CODEC.decodeBreach(buffer.readByteArray(WarpCodec.BREACH_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing warp breach bytes");
        }
        return cue;
    }

    /** @return whether the player's client accepted the channel and was sent the cue */
    public static boolean send(ServerPlayer player, Warp.Breach cue) {
        if (player == null || !ServerPlayNetworking.canSend(player, BREACH)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, cue);
        ServerPlayNetworking.send(player, BREACH, buffer);
        return true;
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
    public static boolean send(ServerPlayer player, long ship, Warp.Progress progress) {
        return send(player, ship, progress, false);
    }

    /**
     * Tells a player that a ship's warp is no longer theirs (see {@link CrewRecord#released}).
     *
     * @param player the player
     * @param ship the ship, by the engine id they were told her records under
     * @return whether the player's client accepted the channel and was sent it
     */
    public static boolean release(ServerPlayer player, long ship) {
        return send(player, ship, Warp.Progress.idle(), true);
    }

    private static boolean send(ServerPlayer player, long ship, Warp.Progress progress, boolean released) {
        if (player == null || !ServerPlayNetworking.canSend(player, STATE)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, ship, progress, released);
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
