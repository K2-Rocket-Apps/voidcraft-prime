package dev.voidcraft.adapter.fabric.audio;

import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells nearby clients that something the server just committed at a block is worth a sound.
 *
 * <p>It carries what happened and where, never a sound: the client decides what, if anything, to play, through
 * {@code CombatAudio}, its rate limits and the viewer's settings. It is sent to the players tracking the block's
 * chunk, which for a block on a ship is everyone the ship is sent to.
 */
public final class ShipCuePacket {

    /** The channel. */
    public static final ResourceLocation CHANNEL = new ResourceLocation(CombatSounds.NAMESPACE, "ship_cue");

    /** The wire size of one payload. */
    public static final int ENCODED_BYTES = 13;

    /** What happened. The wire carries the ordinal, so new kinds are appended. */
    public enum Kind {
        /** A pressure or blast door opened. */
        DOOR_OPENED,
        /** A pressure or blast door closed. */
        DOOR_CLOSED,
        /** An airlock began equalising. */
        AIRLOCK_EQUALISING,
        /** A breaker's committed position went from closed to open, by anyone or an overload trip. */
        BREAKER_OPENED,
        /** A breaker's committed position went from open to closed. */
        BREAKER_CLOSED,
        /** The ship's life support lock came on; sent at her Engineering consoles. */
        LIFE_SUPPORT_LOCK_ON,
        /** The ship's last locked network unlocked, or the off order landed; sent at her Engineering consoles. */
        LIFE_SUPPORT_LOCK_OFF
    }

    /**
     * One event.
     *
     * @param kindOrdinal {@link Kind}'s ordinal
     * @param x the block's x in its level (a shipyard cell for a block on a ship)
     * @param y the block's y
     * @param z the block's z
     */
    public record Payload(int kindOrdinal, int x, int y, int z) {
    }

    private ShipCuePacket() {
    }

    /**
     * Writes a payload.
     *
     * @param buf the buffer
     * @param payload the event
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeByte(payload.kindOrdinal());
        buf.writeInt(payload.x());
        buf.writeInt(payload.y());
        buf.writeInt(payload.z());
    }

    /**
     * Reads a payload.
     *
     * @param buf the buffer
     * @return the event as sent; the kind is not yet checked against this client's {@link Kind}
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new Payload(buf.readUnsignedByte(), buf.readInt(), buf.readInt(), buf.readInt());
    }

    /**
     * The kind a payload names.
     *
     * @param payload the event
     * @return the kind, or null when this build does not know it
     */
    public static Kind kindOf(Payload payload) {
        Kind[] kinds = Kind.values();
        return payload.kindOrdinal() >= 0 && payload.kindOrdinal() < kinds.length ? kinds[payload.kindOrdinal()] : null;
    }

    /**
     * Sends an event to every player tracking the block.
     *
     * @param level the block's level
     * @param pos the block
     * @param kind what happened
     */
    public static void broadcast(ServerLevel level, BlockPos pos, Kind kind) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(kind, "kind");
        Payload payload = new Payload(kind.ordinal(), pos.getX(), pos.getY(), pos.getZ());
        for (ServerPlayer player : PlayerLookup.tracking(level, pos)) {
            if (!ServerPlayNetworking.canSend(player, CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            write(buf, payload);
            ServerPlayNetworking.send(player, CHANNEL, buf);
        }
    }
}
