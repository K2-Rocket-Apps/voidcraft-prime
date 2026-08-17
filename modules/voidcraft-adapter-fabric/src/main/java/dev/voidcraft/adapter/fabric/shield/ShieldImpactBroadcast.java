package dev.voidcraft.adapter.fabric.shield;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends committed shield impacts to the clients that can see them.
 *
 * <p>Interest is <b>visibility</b>, deliberately, and it is the same rule Issue #22 states for
 * opponents: "opponents receive only visible effects". An exterior ripple is a visible effect —
 * anyone in line of sight watches the shot arrive and the field flare — so the interest test is
 * distance in the struck ship's own dimension, not crew membership. Nothing in the payload is
 * crew-only knowledge, which is what makes that safe; the crew-only channel remains the role-scoped
 * {@code ShieldQuadrantPowerProjection}, and it does not travel here.
 *
 * <p>The radius is a fixed bound rather than a per-player view distance because it also bounds the
 * work: an impact costs at most one small packet per nearby player, and a client that never
 * receives one renders nothing.
 */
public final class ShieldImpactBroadcast {

    /**
     * How far from an impact a client is told about it, in metres. Twelve chunks: comfortably
     * inside any server's entity tracking range, so a client told about a ripple is a client that
     * already has the ship loaded to draw it on.
     */
    public static final double INTEREST_RADIUS_METRES = 192.0;

    private ShieldImpactBroadcast() {
    }

    /**
     * Sends one impact to every player near it in the given dimension.
     *
     * @param server the running server
     * @param dimensionId the struck ship's dimension, as {@code namespace:path}
     * @param worldX the impact's world x
     * @param worldY the impact's world y
     * @param worldZ the impact's world z
     * @param payload the impact
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionId,
            double worldX,
            double worldY,
            double worldZ,
            ShieldImpactPacket.Payload payload) {
        if (server == null || dimensionId == null || payload == null) {
            return 0;
        }
        double radiusSquared = INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimensionId.equals(player.level().dimension().location().toString())) {
                continue;
            }
            if (player.distanceToSqr(worldX, worldY, worldZ) > radiusSquared) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, ShieldImpactPacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            ShieldImpactPacket.write(buf, payload);
            ServerPlayNetworking.send(player, ShieldImpactPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
