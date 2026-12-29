package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.transporter.TransportEffects;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0152 Amendment 5: a passenger is not drawn for the two ticks either side of the server's move, so nobody sees
 * them stand at the source after the dematerialize or snap into the destination before the materialize. Every entity
 * the level draws is asked here first. It only hides what a server cycle event names.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherTransportMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void voidcraft$hideTransportingPassenger(E entity, Frustum frustum, double cameraX,
            double cameraY, double cameraZ, CallbackInfoReturnable<Boolean> callback) {
        if (entity != null && (TransportEffects.hides(entity.getUUID())
                || dev.voidcraft.adapter.fabric.client.warp.WarpCamera.hides(entity))) {
            callback.setReturnValue(false);
        }
    }
}
