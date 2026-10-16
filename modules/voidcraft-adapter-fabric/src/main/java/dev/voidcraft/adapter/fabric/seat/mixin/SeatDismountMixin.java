package dev.voidcraft.adapter.fabric.seat.mixin;

import dev.voidcraft.adapter.fabric.seat.SeatService;
import dev.voidcraft.adapter.fabric.seat.VoidcraftSeatEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sneaking does not tip a seated player out of a Voidcraft chair (ADR-0128 D6).
 *
 * <p>A chair's occupant uses the sneak key as a modifier, and standing up has to put them on the deck through the
 * ship's frame, not wherever vanilla's dismount would drop them. So vanilla's sneak-to-dismount is withheld while a
 * Voidcraft seat is ridden, and the seat service stands them up instead: on the seat's own stand request, or, as a
 * failsafe that needs nothing of Voidcraft's client, once the sneak key has been held for two seconds.
 *
 * <p>It withholds the dismount only from a player the seat service still counts as seated. A rider it has no entry for
 * (a stand that failed half way, a seat left over from a reload) gets vanilla's sneak-to-dismount at once, so nothing
 * can hold a player in a chair the service has forgotten.
 */
@Mixin(Player.class)
public abstract class SeatDismountMixin {

    @Inject(method = "wantsToStopRiding", at = @At("HEAD"), cancellable = true)
    private void voidcraft$stayInTheChair(CallbackInfoReturnable<Boolean> cir) {
        Player self = (Player) (Object) this;
        if (self.getVehicle() instanceof VoidcraftSeatEntity && self instanceof ServerPlayer server
                && SeatService.isSeated(server)) {
            cir.setReturnValue(false);
        }
    }
}
