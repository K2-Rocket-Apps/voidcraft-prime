package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0107: the server runs vanilla travel on its own copy of a player too, and for a weightless
 * player that built world gravity into the server's velocity — which the next hurt then sent to the
 * client as knockback, flinging a player who stepped out of an airlock away at up to 78 m/s. A
 * review found it. For a weightless player the server's travel does nothing: the client owns the
 * drift, and the server's velocity stays what was last applied to it.
 */
@Mixin(Player.class)
public abstract class PlayerTravelWeightlessMixin {

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void voidcraft$serverWeightless(Vec3 input, CallbackInfo callback) {
        if ((Object) this instanceof ServerPlayer player && SpaceWeightless.isWeightless(player)) {
            callback.cancel();
        }
    }
}
