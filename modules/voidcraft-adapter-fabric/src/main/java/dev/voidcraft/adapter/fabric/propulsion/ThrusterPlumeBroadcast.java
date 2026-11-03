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
 * within 192 metres. It remains true, and is stated in ADR-0042 rather than glossed, that a
 * receiver behind cover gets the same coordinates as one in the open, and that an actuator buried
 * inside a hull discloses its position while it fires.
 *
 * <p><b>Interest is measured from the nozzles, not from the hull's anchor.</b> A capital hull can
 * be longer than the radius, so a sphere centred on {@code ShipFrame.worldAnchor()} would refuse a
 * player standing on their own ship's aft deck while an engine fires ten metres away. The caller
 * passes the world positions of the plumes actually being published and the test is against the
 * nearest of them; the anchor is used only when the set is empty, which is the packet that says a
 * ship has stopped burning.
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
     * Whether a viewer at one world point is close enough to a source to be told about it.
     *
     * <p>The interest rule itself, separated from the loop that applies it, because the loop needs
     * a running {@code MinecraftServer} and the rule does not — so the audience for a burn can be
     * asserted without standing up a server.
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
     * Whether a viewer is within the radius of any one of a ship's published sources.
     *
     * @param worldXyz the sources' world coordinates, three doubles per source; a length that is
     *     not a positive multiple of three tells nobody, because a malformed audience is not one
     *     to guess at
     * @param viewerX the viewer's world x
     * @param viewerY the viewer's world y
     * @param viewerZ the viewer's world z
     * @return true when at least one source is within {@link #INTEREST_RADIUS_METRES}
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
     * Sends one ship's plume set to every player within {@link #INTEREST_RADIUS_METRES} of one of
     * its nozzles, in the given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the ship's dimension namespace
     * @param dimensionPath the ship's dimension path
     * @param sourcesWorldXyz the world coordinates the interest test is measured from — the
     *     published plumes' own positions, or the ship's anchor when the set is empty — three
     *     doubles per source
     * @param payload the plume set, possibly empty for a ship that has stopped burning
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double[] sourcesWorldXyz,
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
            if (!withinInterestOfAny(
                    sourcesWorldXyz, player.getX(), player.getY(), player.getZ())) {
                continue;
            }
            if (!ServerPlayNetworking.canSend(player, ThrusterPlumePacket.CHANNEL)) {
                continue;
            }
            // ADR-0148: a cloaked or camouflaged ship's plumes are not told to anyone outside her. They are sent her
            // empty set instead, so a plume they already hold is cut at once rather than left to go stale on an
            // invisible hull (the set carries no position).
            boolean hidden = dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.hiddenFrom(payload.shipId(),
                    player);
            FriendlyByteBuf buf = PacketByteBufs.create();
            ThrusterPlumePacket.write(buf, hidden
                    ? new ThrusterPlumePacket.Payload(payload.shipId(), payload.modelAnchor(), java.util.List.of())
                    : payload);
            ServerPlayNetworking.send(player, ThrusterPlumePacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
