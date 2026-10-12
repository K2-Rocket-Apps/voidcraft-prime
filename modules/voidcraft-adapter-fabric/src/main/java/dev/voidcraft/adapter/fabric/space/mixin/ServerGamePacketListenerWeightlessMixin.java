package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0107: a weightless player is not flying, drifting into a hull is not a fall, and a teleport
 * is a new line.
 *
 * <p>Vanilla marks a player who hangs in the air with no block around them as floating and kicks
 * them after four seconds unless the server allows flight; Valkyrien Skies' default configuration
 * already disables that kick, and this keeps it off for weightless players if VS's movement checks
 * are ever enabled, while leaving it intact for everyone else. Fall distance is reset per movement
 * packet, because vanilla applies fall damage per packet. Both run after the handler has moved onto
 * the server thread: a review found the first revision's HEAD injection running first on the network
 * thread. A server-side teleport tells the drift check the player's line was reset.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerWeightlessMixin {

    @Shadow
    public ServerPlayer player;

    @Shadow
    private boolean clientIsFloating;

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
                    + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
                    + "Lnet/minecraft/server/level/ServerLevel;)V",
            shift = At.Shift.AFTER))
    private void voidcraft$weightlessDoesNotFall(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (player != null && SpaceWeightless.isWeightless(player)) {
            player.resetFallDistance();
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void voidcraft$weightlessIsNotFlying(ServerboundMovePlayerPacket packet, CallbackInfo callback) {
        if (player != null && SpaceWeightless.isWeightless(player)) {
            clientIsFloating = false;
        }
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("TAIL"))
    private void voidcraft$teleportIsANewLine(double x, double y, double z, float yaw, float pitch,
            Set<RelativeMovement> relative, CallbackInfo callback) {
        if (player != null) {
            // The client keeps its velocity only on the axes the teleport moved it relatively; an
            // absolute teleport stops it there. Issue #37's live run found the first revision taking
            // the old velocity as the new line, so an honest player teleported off a climbing hull was
            // expected to keep climbing and was rewound for standing still.
            net.minecraft.world.phys.Vec3 kept = player.getDeltaMovement();
            SpaceWeightless.noteImpulse(player, new net.minecraft.world.phys.Vec3(
                    relative.contains(RelativeMovement.X) ? kept.x : 0.0,
                    relative.contains(RelativeMovement.Y) ? kept.y : 0.0,
                    relative.contains(RelativeMovement.Z) ? kept.z : 0.0));
        }
    }
}
