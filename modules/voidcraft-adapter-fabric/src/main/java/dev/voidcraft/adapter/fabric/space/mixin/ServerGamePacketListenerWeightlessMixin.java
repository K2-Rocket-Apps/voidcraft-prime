package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0107: a weightless player is not flying, and drifting into a hull is not a fall.
 *
 * <p>Vanilla marks a player who hangs in the air with no block around them as floating and kicks
 * them after four seconds unless the whole server allows flight; in space that is every player who
 * steps off a hull. The mark is cleared after each movement packet only for a player the
 * life-support hook has marked weightless, so the check stays intact for everyone else, including
 * a player held to a deck in space. Fall distance is reset at the head of the handler, because
 * vanilla applies fall damage per movement packet, not per tick. Drift itself is policed by
 * {@code WeightlessDriftCheck}, server-side, per tick.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerWeightlessMixin {

    @Shadow
    public ServerPlayer player;

    @Shadow
    private boolean clientIsFloating;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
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
}
