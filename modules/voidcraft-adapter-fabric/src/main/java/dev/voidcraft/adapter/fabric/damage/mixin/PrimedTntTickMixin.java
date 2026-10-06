package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.damage.VanillaExplosionIngressBridge;
import dev.voidcraft.model.space.WorldPoint;
import net.minecraft.world.entity.item.PrimedTnt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives moving vanilla TNT a physical shield contact before vanilla decrements its fuse. The
 * bridge alone decides server authority, first contact, and the resulting one-off explosion.
 */
@Mixin(PrimedTnt.class)
abstract class PrimedTntTickMixin {

    @Unique private WorldPoint voidcraft$beforeMove;

    @Inject(method = "tick", at = @At("HEAD"))
    private void voidcraft$rememberPosition(CallbackInfo callback) {
        PrimedTnt tnt = (PrimedTnt) (Object) this;
        voidcraft$beforeMove = new WorldPoint(tnt.getX(), tnt.getY(), tnt.getZ());
    }

    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/item/PrimedTnt;setFuse(I)V"), cancellable = true)
    private void voidcraft$contactShield(CallbackInfo callback) {
        PrimedTnt tnt = (PrimedTnt) (Object) this;
        if (voidcraft$beforeMove != null
                && VanillaExplosionIngressBridge.contactPrimedTnt(tnt, voidcraft$beforeMove)) {
            callback.cancel();
        }
        voidcraft$beforeMove = null;
    }
}
