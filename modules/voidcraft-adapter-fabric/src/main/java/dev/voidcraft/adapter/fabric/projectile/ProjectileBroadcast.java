package dev.voidcraft.adapter.fabric.projectile;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends committed guided-weapon presentation traffic to the clients that may draw it.
 *
 * <p>The interest rule is the same distance sphere {@code ShieldImpactBroadcast} uses, in the
 * projectile's own dimension, and nothing more: no occlusion test, no frustum test, and no
 * per-player tracking test. A player outside {@link #INTEREST_RADIUS_METRES} is not told; an
 * unmodified client simply draws nothing for a round it was never sent.
 *
 * <p>The radius reuses {@code ShieldImpactBroadcast}'s tuned value rather than introducing a second,
 * untested magic number: a launch flare, an in-flight trail, and an impact or intercept flash are
 * exterior effects of comparable visible scale to a shield ripple, so the same bound that already
 * sits comfortably inside a server's entity tracking range serves both.
 */
public final class ProjectileBroadcast {

    /**
     * How far from a projectile event or snapshot a client is told about it, in metres. Twelve
     * chunks: comfortably inside any server's entity tracking range, so a client told about a round
     * already has whatever it needs loaded to draw it on.
     */
    public static final double INTEREST_RADIUS_METRES = 192.0;

    private ProjectileBroadcast() {
    }

    /**
     * Sends one trajectory snapshot to every player within {@link #INTEREST_RADIUS_METRES} of it in
     * the given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the projectile's dimension namespace
     * @param dimensionPath the projectile's dimension path
     * @param worldX the snapshot's world x
     * @param worldY the snapshot's world y
     * @param worldZ the snapshot's world z
     * @param payload the snapshot
     * @return how many players were told
     */
    public static int broadcastSnapshot(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ProjectileSnapshotPacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null
                || payload == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        double radiusSquared = INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (player.distanceToSqr(worldX, worldY, worldZ) > radiusSquared) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, ProjectileSnapshotPacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            ProjectileSnapshotPacket.write(buf, payload);
            ServerPlayNetworking.send(player, ProjectileSnapshotPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }

    /**
     * Sends one causal event to every player within {@link #INTEREST_RADIUS_METRES} of it in the
     * given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the event's dimension namespace
     * @param dimensionPath the event's dimension path
     * @param worldX the event's world x
     * @param worldY the event's world y
     * @param worldZ the event's world z
     * @param payload the event
     * @return how many players were told
     */
    public static int broadcastEvent(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ProjectileEventPacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null
                || payload == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        double radiusSquared = INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (player.distanceToSqr(worldX, worldY, worldZ) > radiusSquared) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, ProjectileEventPacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            ProjectileEventPacket.write(buf, payload);
            ServerPlayNetworking.send(player, ProjectileEventPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
