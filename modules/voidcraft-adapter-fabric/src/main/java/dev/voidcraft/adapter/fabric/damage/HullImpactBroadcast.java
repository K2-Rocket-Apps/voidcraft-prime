package dev.voidcraft.adapter.fabric.damage;

import java.util.function.Predicate;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends committed hull impacts to the clients that may draw them.
 *
 * <p>The interest rule is the same fixed distance sphere {@code ShieldImpactBroadcast} uses, for
 * the same reason: it bounds the work to one small packet per nearby player rather than trying to
 * model occlusion or tracking. Its own Javadoc's caveats apply unchanged here.
 *
 * <p><b>Two payloads, not one.</b> Every player within interest range is sent {@code visualPayload}
 * (position, region, coarse intensity, no system). A player additionally entitled by
 * {@code damageControlEntitled} — a seat holding {@code CommandDomain.DAMAGE_CONTROL} on the struck
 * ship — is sent {@code stationPayload} instead, which carries the same visual fields plus the
 * struck system's type. This is what keeps "an enemy must not learn a ship's damage state by
 * watching its sparks any more precisely than they could by looking at it" true at the network
 * layer rather than merely at the renderer: the extra detail is never sent to begin with.
 */
public final class HullImpactBroadcast {

    /** Same bound {@code ShieldImpactBroadcast} uses; both effects share one disclosure radius. */
    public static final double INTEREST_RADIUS_METRES = 192.0;

    private HullImpactBroadcast() {
    }

    /**
     * Whether a viewer at one world point is close enough to an impact to be told about it.
     *
     * @param worldX the impact's world x
     * @param worldY the impact's world y
     * @param worldZ the impact's world z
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
     * Sends one impact to every player within {@link #INTEREST_RADIUS_METRES} of it in the given
     * dimension, the entitled station payload to those {@code damageControlEntitled} accepts and
     * the coarser visual payload to everyone else in range.
     *
     * @param server the running server
     * @param dimensionNamespace the struck ship's dimension namespace
     * @param dimensionPath the struck ship's dimension path
     * @param worldX the impact's world x
     * @param worldY the impact's world y
     * @param worldZ the impact's world z
     * @param visualPayload the payload sent to every player in range
     * @param stationPayload the payload sent to an entitled player instead
     * @param damageControlEntitled which in-range players are entitled to {@code stationPayload}
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            HullImpactPacket.Payload visualPayload,
            HullImpactPacket.Payload stationPayload,
            Predicate<ServerPlayer> damageControlEntitled) {
        if (server == null || dimensionNamespace == null || dimensionPath == null
                || visualPayload == null || stationPayload == null || damageControlEntitled == null) {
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
            if (!ServerPlayNetworking.canSend(player, HullImpactPacket.CHANNEL)) {
                continue;
            }
            // ADR-0148: sparks off a cloaked or camouflaged hull would show where she is; the field's own ripple is
            // the one thing an outsider is told of a hit on her.
            if (dev.voidcraft.adapter.fabric.defense.ExteriorVisibility.hiddenFrom(visualPayload.shipId(), player)) {
                continue;
            }
            HullImpactPacket.Payload payload =
                    damageControlEntitled.test(player) ? stationPayload : visualPayload;
            FriendlyByteBuf buf = PacketByteBufs.create();
            HullImpactPacket.write(buf, payload);
            ServerPlayNetworking.send(player, HullImpactPacket.CHANNEL, buf);
            sent++;
        }
        return sent;
    }
}
