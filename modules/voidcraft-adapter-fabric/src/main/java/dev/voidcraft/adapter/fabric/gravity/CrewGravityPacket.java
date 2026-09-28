package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * ADR-0079: tells one player whether their ship's artificial gravity holds them, and which ship.
 *
 * <p>Sent only to the player it is about, and only when it changes. It carries no position: the
 * client already has the ship's live transform, and the server already accepts that client's
 * movement exactly as it does for any player standing on a Valkyrien Skies deck.
 */
public final class CrewGravityPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "crew_gravity");

    /**
     * One player's gravity state.
     *
     * @param held whether a live field holds them
     * @param shipId the Valkyrien Skies id of the ship whose field it is, 0 when not held
     */
    public record Payload(boolean held, long shipId) {

        /** Not held by any field. */
        public static final Payload RELEASED = new Payload(false, 0L);

        public Payload {
            if (held == (shipId == 0L)) {
                throw new IllegalArgumentException("a held player names a ship and a released one does not");
            }
        }
    }

    private CrewGravityPacket() {
    }

    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeBoolean(payload.held());
        buf.writeLong(payload.shipId());
    }

    /**
     * @throws IllegalArgumentException for a held state with no ship, or a released one with one
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean held = buf.readBoolean();
        long shipId = buf.readLong();
        return new Payload(held, shipId);
    }

    /**
     * Sends one player their state, when their client can receive it.
     *
     * @param player the player
     * @param payload their state
     */
    public static void send(ServerPlayer player, Payload payload) {
        if (player == null || !ServerPlayNetworking.canSend(player, CHANNEL)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        write(buf, payload);
        ServerPlayNetworking.send(player, CHANNEL, buf);
    }

    /**
     * Tells a player, above their hotbar, that the deck just took or let go of them.
     *
     * @param player the player
     * @param held whether a field now holds them
     */
    public static void announce(ServerPlayer player, boolean held) {
        player.displayClientMessage(
                Component.translatable(held ? "voidcraft.gravity.engaged" : "voidcraft.gravity.released"), true);
    }
}
