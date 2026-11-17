package dev.voidcraft.adapter.fabric.weapon;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends flak turret packets to the clients near enough to see the turret (Issue #716). A shot uses the
 * weapon-fire radius every other shot is announced within; a turret's lay is a detail seen closer, so its
 * stream goes out over {@link #STATUS_RADIUS_METRES}. A distance sphere in the ship's dimension, nothing
 * more, as {@link WeaponFireBroadcast} documents.
 */
public final class FlakTurretBroadcast {

    /** How far a shot is announced: the weapon-fire radius. */
    public static final double SHOT_RADIUS_METRES = WeaponFireBroadcast.INTEREST_RADIUS_METRES;

    /** How far a burst is announced: a capital burst is seen across a battle. */
    public static final double BURST_RADIUS_METRES = 320.0;

    /** How far a turret's lay and charge are streamed. */
    public static final double STATUS_RADIUS_METRES = 128.0;

    private FlakTurretBroadcast() {
    }

    /** @return how many players were told */
    public static int shot(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double worldX, double worldY, double worldZ, FlakTurretPackets.Shot shot) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ, SHOT_RADIUS_METRES,
                FlakTurretPackets.SHOT_CHANNEL, buf -> FlakTurretPackets.write(buf, shot));
    }

    /** @return how many players were told */
    public static int burst(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            FlakTurretPackets.Burst burst) {
        return send(server, dimensionNamespace, dimensionPath, burst.x(), burst.y(), burst.z(), BURST_RADIUS_METRES,
                FlakTurretPackets.BURST_CHANNEL, buf -> FlakTurretPackets.write(buf, burst));
    }

    /** How far a committed flak hit is announced: as far as its burst. */
    public static final double IMPACT_RADIUS_METRES = BURST_RADIUS_METRES;

    /** @return how many players were told */
    public static int impact(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double worldX, double worldY, double worldZ, FlakTurretPackets.Impact impact) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ, IMPACT_RADIUS_METRES,
                FlakTurretPackets.IMPACT_CHANNEL, buf -> FlakTurretPackets.write(buf, impact));
    }

    /** @return how many players were told */
    public static int status(MinecraftServer server, String dimensionNamespace, String dimensionPath,
            double worldX, double worldY, double worldZ, FlakTurretPackets.Status status) {
        return send(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ, STATUS_RADIUS_METRES,
                FlakTurretPackets.STATUS_CHANNEL, buf -> FlakTurretPackets.write(buf, status));
    }

    /** The interest rule, separate from the loop because the loop needs a server. */
    public static boolean within(double radius, double x, double y, double z, double vx, double vy, double vz) {
        double dx = vx - x;
        double dy = vy - y;
        double dz = vz - z;
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    private static int send(MinecraftServer server, String namespace, String path, double x, double y, double z,
            double radius, ResourceLocation channel, java.util.function.Consumer<FriendlyByteBuf> body) {
        if (server == null || namespace == null || path == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(namespace, path);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())
                    || !within(radius, x, y, z, player.getX(), player.getY(), player.getZ())
                    || !ServerPlayNetworking.canSend(player, channel)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            body.accept(buf);
            ServerPlayNetworking.send(player, channel, buf);
            sent++;
        }
        return sent;
    }
}
