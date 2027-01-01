package dev.voidcraft.adapter.fabric.gravity.mixin;

import dev.voidcraft.adapter.fabric.gravity.PlacementSettle;
import java.util.Locale;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The Cosco hang (2026-12-29): a player the server has just put aboard a moved ship, whose client then reports a
 * position far from where the server holds them, is teleported to whichever of the two is nearer the placement
 * instead of being moved through her hull ({@link PlacementSettle}). Runs on the server thread, after vanilla has
 * rescheduled the packet onto it, and leaves
 * a packet vanilla would ignore (a teleport not yet acknowledged, a passenger, the end credits) to vanilla.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerPlacementMixin {

    @Unique
    private static final Logger VOIDCRAFT$LOGGER = LoggerFactory.getLogger("voidcraft/placement");

    @Shadow
    public ServerPlayer player;

    @Shadow
    private Vec3 awaitingPositionFromClient;

    @Shadow
    public abstract void teleport(double x, double y, double z, float yaw, float pitch);

    @Inject(method = "handleMovePlayer", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
                    + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
                    + "Lnet/minecraft/server/level/ServerLevel;)V"))
    private void voidcraft$settlingPlayersAreNotSwept(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (!PlacementSettle.ENABLED || awaitingPositionFromClient != null || player.isPassenger() || player.wonGame) {
            return;
        }
        double x = packet.getX(player.getX());
        double y = packet.getY(player.getY());
        double z = packet.getZ(player.getZ());
        long now = System.nanoTime();
        PlacementSettle settle = PlacementSettle.server();
        if (!settle.refuses(player.getUUID(), player.getX(), player.getY(), player.getZ(), x, y, z, now)) {
            return;
        }
        double[] to = settle.sendTo(player.getUUID(), player.getX(), player.getY(), player.getZ(), x, y, z, now);
        VOIDCRAFT$LOGGER.info(String.format(Locale.ROOT, "PLACE-SETTLE %s reported (%.1f, %.1f, %.1f), %.1f m from"
                + " where the server held them (%.1f, %.1f, %.1f): put at (%.1f, %.1f, %.1f), not moved",
                player.getScoreboardName(), x, y, z, Math.sqrt(player.distanceToSqr(x, y, z)), player.getX(),
                player.getY(), player.getZ(), to[0], to[1], to[2]));
        // Cancelling also skips Valkyrien Skies' own application, at this handler's tail, of a queued report in her
        // frame for this packet.
        teleport(to[0], to[1], to[2], player.getYRot(), player.getXRot());
        callback.cancel();
    }
}
