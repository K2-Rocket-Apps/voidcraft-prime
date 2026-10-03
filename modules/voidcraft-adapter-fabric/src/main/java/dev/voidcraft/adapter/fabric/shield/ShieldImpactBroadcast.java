package dev.voidcraft.adapter.fabric.shield;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ResourceLocationException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Sends committed shield impacts to the clients that may draw them.
 *
 * <p><b>The interest rule is a distance sphere in the struck ship’s dimension, plus the ship's own
 * neighbourhood.</b> A viewer within {@link #INTEREST_RADIUS_METRES} of the field box of the ship that
 * was struck is told too ({@link ViewerInterest}): on a capital hull the sphere alone left her own crew
 * blind to every hit more than 192 m from where they stood. The rest holds as written: there is no
 * occlusion test, no frustum test, and no per-player tracking test: a player
 * 190 m away behind an asteroid, inside a hull, or facing the other way is told, and an unmodified
 * client simply draws nothing for a ship it has not loaded. That is stated plainly here because
 * the alternative — claiming line of sight and implementing a sphere — is the kind of gap between
 * prose and code that outlives the person who wrote both.
 *
 * <p>It is nonetheless the right shape for what rides here. Issue #22's rule for opponents is that
 * they "receive only visible effects", and an exterior ripple is exactly that: which face flared
 * and how hard, both of which anyone watching the exchange can see. Nothing in the payload is
 * crew-only knowledge — the crew-only channel remains the role-scoped
 * {@code ShieldQuadrantPowerProjection}, and it does not travel here — and a fully bypassed hit is
 * refused upstream so the event's mere existence cannot be read as a frequency match. What a
 * hidden receiver learns beyond a visible one is the struck face, the impact's position on the
 * defender's own axes, and that face's field-box size; a tighter gate is recorded as future work
 * in ADR-0023 rather than claimed here.
 *
 * <p>The radius is a fixed bound rather than a per-player view distance because it also bounds the
 * work: an impact costs at most one small packet per nearby player.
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
     * Whether a viewer at one world point is close enough to an impact to be told about it.
     *
     * <p>The interest rule itself, separated from the loop that applies it, because the loop needs
     * a running {@code MinecraftServer} and the rule does not. Splitting them means the audience
     * for an impact can be decided — and asserted — without standing up a server, which is the
     * difference between a disclosure rule that is tested and one that is only described.
     *
     * <p>Dimension equality is the caller's half of the test, because a dimension is compared as an
     * identifier rather than as a distance.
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
     * A second way for a viewer to be interested in an impact, besides being near it: being near the
     * struck ship's field as a whole. A ship's length is not bounded by {@link #INTEREST_RADIUS_METRES},
     * and on a 523 m hull the crew on her bridge are further than that from a hit on her bow while being
     * inside the field that stopped it.
     */
    @FunctionalInterface
    public interface ViewerInterest {

        /** A rule that adds no one. */
        ViewerInterest NONE = (x, y, z) -> false;

        /**
         * @param viewerX the viewer's world x
         * @param viewerY the viewer's world y
         * @param viewerZ the viewer's world z
         * @return true when this viewer is to be told although they are far from the impact
         */
        boolean interested(double viewerX, double viewerY, double viewerZ);
    }

    /**
     * Sends one impact to every player within {@link #INTEREST_RADIUS_METRES} of it in the given
     * dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the struck ship's dimension namespace
     * @param dimensionPath the struck ship's dimension path
     * @param worldX the impact's world x
     * @param worldY the impact's world y
     * @param worldZ the impact's world z
     * @param payload the impact
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ShieldImpactPacket.Payload payload) {
        return broadcast(server, dimensionNamespace, dimensionPath, worldX, worldY, worldZ, payload,
                ViewerInterest.NONE);
    }

    /**
     * Sends one impact to every player within {@link #INTEREST_RADIUS_METRES} of it, and to every
     * player the interest rule adds, in the given dimension.
     *
     * @param server the running server
     * @param dimensionNamespace the struck ship's dimension namespace
     * @param dimensionPath the struck ship's dimension path
     * @param worldX the impact's world x
     * @param worldY the impact's world y
     * @param worldZ the impact's world z
     * @param payload the impact
     * @param alsoInterestedOrNull who else is to be told, by where they stand; null adds no one
     * @return how many players were told
     */
    public static int broadcast(
            MinecraftServer server,
            String dimensionNamespace,
            String dimensionPath,
            double worldX,
            double worldY,
            double worldZ,
            ShieldImpactPacket.Payload payload,
            ViewerInterest alsoInterestedOrNull) {
        ViewerInterest alsoInterested = alsoInterestedOrNull == null ? ViewerInterest.NONE : alsoInterestedOrNull;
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
                            worldX, worldY, worldZ, player.getX(), player.getY(), player.getZ())
                    && !alsoInterested.interested(player.getX(), player.getY(), player.getZ())) {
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
