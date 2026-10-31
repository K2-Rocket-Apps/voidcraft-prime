package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.player.VsPlayerContinuity;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.mixinducks.world.entity.PlayerDuck;

/**
 * ADR-0145: a respawn's new {@code ServerPlayer} continues its old one's Valkyrien Skies identity.
 *
 * <p>{@code PlayerList.respawn} builds a new {@code ServerPlayer} for the same connection and copies the old one into
 * it with {@code restoreFrom}, before the new one joins the player list Valkyrien Skies reads at the start of the next
 * tick, so nothing has hashed the new wrapper yet. Here the new wrapper adopts the old one's identity and the old one
 * is linked to it ({@link VsPlayerContinuity#succeed}). A {@code restoreFrom} between players on different connections
 * is not a respawn and is left alone.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerVsIdentityMixin {

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void voidcraft$continueVsIdentity(ServerPlayer previous, boolean keepEverything, CallbackInfo callback) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (previous.connection == null || previous.connection != self.connection) {
            return;
        }
        Object before = ((PlayerDuck) previous).vs_getPlayer();
        Object after = ((PlayerDuck) self).vs_getPlayer();
        if (before instanceof VsPlayerContinuity.Link old && after instanceof VsPlayerContinuity.Link next) {
            VsPlayerContinuity.succeed(old, next);
        }
    }
}
