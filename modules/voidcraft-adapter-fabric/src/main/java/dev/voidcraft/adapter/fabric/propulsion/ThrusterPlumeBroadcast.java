package dev.voidcraft.adapter.fabric.propulsion;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends one ship's visible exhaust to the clients that may draw it.
 *
 * <p><b>The interest rule is a distance sphere in the ship's dimension, and nothing more</b> —
 * the same rule, and the same honest limitation, as {@code ShieldImpactBroadcast}: no occlusion
 * test, no frustum test, no per-player tracking test. A player behind an asteroid is told, and an
 * unmodified client simply draws nothing for a ship it has not loaded.
 *
 * <p>It is the right shape for what rides here. An exhaust plume is emitted light on the outside
 * of a hull: anyone watching a ship burn can see which nozzles lit and how hard. What a hidden
 * receiver learns beyond a visible one is therefore the ship-local position of the actuators that
 * are <i>currently firing</i> — and that set is decided server-side by
 * {@code ThrusterPlumeProjector}, which publishes nothing for an idle, starved, or destroyed
 * actuator precisely so a hull's thruster layout is not disclosed to anyone who happens to be
 * within 192 metres.
 *
 * <p>The radius is a fixed bound rather than a per-player view distance because it also bounds the
 * work: one ship's burn costs at most one small packet per nearby player, at a cadence
 * {@code ThrusterPlumeCadence} caps.
 */
public final class ThrusterPlumeBroadcast {

    /**
     * How far from a ship a client is told about its exhaust, in metres.
     *
     * <p>Twelve chunks, the same radius {@code ShieldImpactBroadcast} and
     * {@code WeaponFireBroadcast} use: comfortably inside any server's entity tracking range, so a
     * client told about a burn is a client that already has the ship loaded to draw it on.
     */
    public static final double INTEREST_RADIUS_METRES = 192.0;

    private ThrusterPlumeBroadcast() {
    }

    /**
     * Whether a viewer at one world point is close enough to a ship to be told about its exhaust.
     *
     * <p>The interest rule itself, separated from the loop that applies it, because the loop needs
     * a running {@code MinecraftServer} and the rule does not — so the audience for a burn can be
     * asserted without standing up a server.
     *
     * @param worldX the ship's world x
     * @param worldY the ship's world y
     * @param worldZ the ship's world z
     * @param viewerX the viewer's world x
     * @param viewerY the viewer's world y
     * @param viewerZ the viewer's world z
     * @return true when the viewer is within {@link #INTEREST_RADIUS_METRES}
     */
    public static boolean withinInterest(
            double worldX,
            double worldY,
            double worldZ,
            double viewerX,
            double viewerY,
            double viewerZ) {
        double dx = viewerX - worldX;
        double dy = viewerY - worldY;
        double dz = viewerZ - worldZ;
        return dx * dx + dy * dy + dz * dz
                <= INTEREST_RADIUS_METRES * INTEREST_RADIUS_METRES;
    }

    /**
     * Sends one ship's plume set to every player within {@link #INTEREST_RADIUS_METRES} of it in
     * the given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the ship's dimension namespace
     * @param dimensionPath the ship's dimension path
     * @param worldX the ship's world x
     * @param worldY the ship's world y
     * @param worldZ the ship's world z
     * @param payload the plume set, possibly empty for a ship that has stopped burning
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ThrusterPlumePacket.Payload payload) {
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
        int sent = 0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dimension.equals(player.level().dimension().location())) {
                continue;
            }
            if (!withinInterest(
                    worldX, worldY, worldZ, player.getX(), player.getY(), player.getZ())) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, ThrusterPlumePacket.CHANNEL)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            ThrusterPlumePacket.write(buf, payload);
            ServerPlayNetworking.send(player, ThrusterPlumePacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
