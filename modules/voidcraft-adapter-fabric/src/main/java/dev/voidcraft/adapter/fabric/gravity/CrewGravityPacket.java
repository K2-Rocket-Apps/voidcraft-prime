package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * ADR-0079: tells one player whether their ship's artificial gravity holds them, and which ship.
 *
 * <p>Sent only to the player it is about, and only when it changes, or when the server has just
 * put them somewhere on that ship. Walking needs no position from the server: the client already
 * has the ship's live transform, and the server already accepts that client's movement exactly as
 * it does for any player standing on a Valkyrien Skies deck. A server move is the exception. A
 * turbolift decides its world point on the tick it runs, and a ship under way has carried her pad
 * past that point by the time the client hears of it, so the move also names the point in her
 * own frame.
 */
public final class CrewGravityPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "crew_gravity");

    /**
     * One player's gravity state.
     *
     * @param held whether a live field holds them
     * @param shipId the Valkyrien Skies id of the ship whose field it is, 0 when not held
     * @param placedAt where the server has just put their feet, in that ship's own frame; empty
     *     when it did not move them
     */
    public record Payload(boolean held, long shipId, Optional<ModelPoint> placedAt) {

        /** Not held by any field. */
        public static final Payload RELEASED = new Payload(false, 0L);

        public Payload {
            Objects.requireNonNull(placedAt, "placedAt");
            if (held == (shipId == 0L)) {
                throw new IllegalArgumentException("a held player names a ship and a released one does not");
            }
            if (!held && placedAt.isPresent()) {
                throw new IllegalArgumentException("only a held player is placed in a ship's frame");
            }
        }

        /**
         * @param held whether a live field holds them
         * @param shipId the ship whose field it is, 0 when not held
         */
        public Payload(boolean held, long shipId) {
            this(held, shipId, Optional.empty());
        }
    }

    private CrewGravityPacket() {
    }

    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeBoolean(payload.held());
        buf.writeLong(payload.shipId());
        buf.writeBoolean(payload.placedAt().isPresent());
        payload.placedAt().ifPresent(point -> {
            buf.writeDouble(point.x());
            buf.writeDouble(point.y());
            buf.writeDouble(point.z());
        });
    }

    /**
     * @throws IllegalArgumentException for a held state with no ship, a released one with one, a
     *     released one placed on a ship, or a placement that is not a finite point
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean held = buf.readBoolean();
        long shipId = buf.readLong();
        Optional<ModelPoint> placedAt = Optional.empty();
        if (buf.readBoolean()) {
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("a placement must be a finite point");
            }
            placedAt = Optional.of(new ModelPoint(x, y, z));
        }
        return new Payload(held, shipId, placedAt);
    }

    /**
     * @param player a player online
     * @return whether their client can be told: it names its channels a moment after it joins
     */
    public static boolean reaches(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, CHANNEL);
    }

    /**
     * Sends one player their state, when their client can receive it.
     *
     * <p>A client that has not yet registered the channel (it is still joining) is not sent
     * anything, and the answer says so: the caller must not record the state as told, or a player
     * who joins standing on a deck would be held by the server and never by their own client.
     *
     * @param player the player
     * @param payload their state
     * @return true when the packet went out
     */
    public static boolean send(ServerPlayer player, Payload payload) {
        if (player == null || !reaches(player)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        write(buf, payload);
        ServerPlayNetworking.send(player, CHANNEL, buf);
        return true;
    }

    /**
     * Tells a player, above their hotbar, that the deck just took or let go of them.
     *
     * @param player the player
     * @param held whether a field now holds them
     */
    public static void announce(ServerPlayer player, boolean held) {
        // ADR-0107: in voidcraft:space there is no world gravity to fall back on.
        String released = player.level().dimension().equals(dev.voidcraft.adapter.fabric.space.SpaceDimension.LEVEL)
                ? "voidcraft.gravity.released_weightless" : "voidcraft.gravity.released";
        player.displayClientMessage(Component.translatable(held ? "voidcraft.gravity.engaged" : released), true);
    }
}
