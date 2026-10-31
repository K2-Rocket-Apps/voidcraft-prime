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
 * <p>{@code PlayerList.respawn} builds a new {@code ServerPlayer} and copies the old one into it with
 * {@code restoreFrom}, before the new one joins the player list Valkyrien Skies reads at the start of the next tick.
 * Linking the old wrapper to the new one here means every wrapper Valkyrien Skies kept (as map keys, chunk watchers)
 * resolves to the live entity from that tick on ({@link VsPlayerContinuity#succeed}).
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerVsIdentityMixin {

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void voidcraft$continueVsIdentity(ServerPlayer previous, boolean keepEverything, CallbackInfo callback) {
        Object before = ((PlayerDuck) previous).vs_getPlayer();
        Object after = ((PlayerDuck) (Object) this).vs_getPlayer();
        if (before instanceof VsPlayerContinuity.Link old && after instanceof VsPlayerContinuity.Link next) {
            VsPlayerContinuity.succeed(old, next);
        }
    }
}
