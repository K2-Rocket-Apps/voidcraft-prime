package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.personal.AegisServer;
import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
abstract class ArrowShieldMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void voidcraft$intercept(CallbackInfo ci) {
        AbstractArrow arrow = (AbstractArrow) (Object) this;
        if (!arrow.level().isClientSide && AegisServer.intercept(arrow)) ci.cancel();
    }
}
