package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0107: in vacuum the air bar shows the suit's tank, set by the life-support hook. Vanilla adds
 * four air a tick to anyone out of water, and the hook setting it back made the air value change
 * twice a tick — an entity-data packet every tick to the player and everyone tracking them, which a
 * review found. In vacuum, vanilla's refill is held at the current value.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityAirSupplyMixin {

    @Inject(method = "increaseAirSupply", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noRefillInVacuum(int air, CallbackInfoReturnable<Integer> callback) {
        if ((Object) this instanceof ServerPlayer player && SpaceWeightless.isInVacuum(player)) {
            callback.setReturnValue(air);
        }
    }
}
