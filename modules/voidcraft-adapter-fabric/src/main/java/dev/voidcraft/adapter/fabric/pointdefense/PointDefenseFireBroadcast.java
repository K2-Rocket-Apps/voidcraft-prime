package dev.voidcraft.adapter.fabric.pointdefense;

import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends one ship's point-defense volley to the clients that may draw it.
 *
 * <p><b>The same interest discipline as every other combat effect, and the same radius — not a
 * second one.</b> A distance sphere in the firing ship's dimension and nothing more: no occlusion
 * test, no frustum test, no per-player tracking test, exactly as {@code WeaponFireBroadcast}
 * documents for its own channel. {@link #INTEREST_RADIUS_METRES} is that class's constant, so a
 * change to how far a shot is announced moves both together.
 *
 * <p><b>Interest is measured from the mounts that fired</b>, as {@code ThrusterPlumeBroadcast}
 * measures from its nozzles and for the same reason: a capital hull can be longer than the radius,
 * so a sphere centred on one point would refuse a player standing beside a mount that is firing.
 * The caller passes the world positions of the mounts in the volley and the test is against the
 * nearest of them.
 */
public final class PointDefenseFireBroadcast {

    /** How far from a mount a client is told it fired, in metres: the weapon-fire radius. */
    public static final double INTEREST_RADIUS_METRES = WeaponFireBroadcast.INTEREST_RADIUS_METRES;

    private PointDefenseFireBroadcast() {
    }

    /**
     * Whether a viewer at one world point is close enough to a source to be told about it.
     *
     * <p>The interest rule itself, separated from the loop that applies it, because the loop needs
     * a running {@code MinecraftServer} and the rule does not.
     *
     * @param worldX the source's world x
     * @param worldY the source's world y
     * @param worldZ the source's world z
     * @param viewerX the viewer's world x
     * @param viewerY the viewer's world y
     * @param viewerZ the viewer's world z
     * @return true when the viewer is within {@link #INTEREST_RADIUS_METRES}
     */
    public static boolean withinInterest(
            double worldX, double worldY, double worldZ, double viewerX, double viewerY, double viewerZ) {
        double dx = viewerX - worldX;
        double dy = viewerY - worldY;
        double dz = viewerZ - worldZ;
        return dx * dx + dy * dy + dz * dz <= INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
    }

    /**
     * Whether a viewer is within the radius of any one of a volley's mounts.
     *
     * @param worldXyz the mounts' world coordinates, three doubles per mount; a length that is not a
     *     positive multiple of three tells nobody, because a malformed audience is not one to guess at
     * @param viewerX the viewer's world x
     * @param viewerY the viewer's world y
     * @param viewerZ the viewer's world z
     * @return true when at least one mount is within {@link #INTEREST_RADIUS_METRES}
     */
    public static boolean withinInterestOfAny(
            double[] worldXyz, double viewerX, double viewerY, double viewerZ) {
        if (worldXyz == null || worldXyz.length == 0 || worldXyz.length % 3 != 0) {
            return false;
        }
        for (int source = 0; source < worldXyz.length; source += 3) {
            if (withinInterest(
                    worldXyz[source], worldXyz[source + 1], worldXyz[source + 2],
                    viewerX, viewerY, viewerZ)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Sends one ship's volley to every player within {@link #INTEREST_RADIUS_METRES} of one of its
     * firing mounts, in the given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the firing ship's dimension namespace
     * @param dimensionPath the firing ship's dimension path
     * @param mountsWorldXyz the world coordinates the interest test is measured from, three doubles
     *     per mount in the volley
     * @param payload the volley
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double[] mountsWorldXyz,
            PointDefenseFirePacket.Payload payload) {
        if (server == null || dimensionNamespace == null || dimensionPath == null || payload == null) {
            return 0;
        }
        ResourceLocation dimension;
        try {
            dimension = new ResourceLocation(dimensionNamespace, dimensionPath);
        } catch (ResourceLocationException malformed) {
            return 0;
        }
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (!withinInterestOfAny(mountsWorldXyz, player.getX(), player.getY(), player.getZ())) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, PointDefenseFirePacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            PointDefenseFirePacket.write(buf, payload);
            ServerPlayNetworking.send(player, PointDefenseFirePacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
