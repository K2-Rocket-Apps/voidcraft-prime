package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0148 D11: the crew, their nametags and anything else inside a camouflaged or cloaked ship are not drawn for a
 * player outside her. Every renderer, Iris's shadow pass included, asks this dispatcher whether to draw an entity.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherHideMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void voidcraft$hideInsideStealthedShip(E entity, Frustum frustum, double x, double y,
            double z, CallbackInfoReturnable<Boolean> callback) {
        if (VsShipHide.hidesEntity(entity)) {
            callback.setReturnValue(false);
        }
    }
}
