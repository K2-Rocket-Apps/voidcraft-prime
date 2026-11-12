package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.transporter.DissolveBufferSource;
import dev.voidcraft.adapter.fabric.client.transporter.TransportEffects;
import java.util.Optional;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Plan section 14.4: a passenger a transport is dissolving is drawn through {@link DissolveBufferSource}, so the body,
 * armour, capes, held items and name tag dissolve together. The draw is the dispatcher's own, called again with the
 * wrapped source; only what a server cycle event names is wrapped.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherDissolveMixin {

    @Unique
    private static final ThreadLocal<Boolean> VOIDCRAFT$WRAPPING = ThreadLocal.withInitial(() -> false);

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void voidcraft$dissolve(E entity, double x, double y, double z, float yaw,
            float partialTick, PoseStack poses, MultiBufferSource buffers, int light, CallbackInfo callback) {
        if (entity == null || VOIDCRAFT$WRAPPING.get()) {
            return;
        }
        Optional<TransportEffects.Dissolve> dissolve = TransportEffects.dissolveOf(entity.getUUID(), partialTick);
        if (dissolve.isEmpty()) {
            return;
        }
        callback.cancel();
        DissolveBufferSource wrapped = DissolveBufferSource.begin(dissolve.get(), x, y, z, entity.getBbHeight());
        VOIDCRAFT$WRAPPING.set(true);
        try {
            ((EntityRenderDispatcher) (Object) this).render(entity, x, y, z, yaw, partialTick, poses, wrapped, light);
        } finally {
            VOIDCRAFT$WRAPPING.set(false);
            wrapped.finish();
        }
    }
}
