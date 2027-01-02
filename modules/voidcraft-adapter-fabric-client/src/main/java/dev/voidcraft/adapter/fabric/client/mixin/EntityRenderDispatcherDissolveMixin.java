package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityAvatar;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.transporter.DissolveBufferSource;
import dev.voidcraft.adapter.fabric.client.transporter.TransportEffects;
import java.util.Optional;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3d;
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
        if (dissolve.isEmpty() || !DissolveBufferSource.needed(dissolve.get())) {
            return;
        }
        callback.cancel();
        DissolveBufferSource wrapped = DissolveBufferSource.begin(dissolve.get(), poses.last().pose(),
                voidcraft$feet(entity, x, y, z, partialTick), entity.getBbHeight(), CrewGravityAvatar.current(entity));
        VOIDCRAFT$WRAPPING.set(true);
        try {
            ((EntityRenderDispatcher) (Object) this).render(entity, x, y, z, yaw, partialTick, poses, wrapped, light);
        } finally {
            VOIDCRAFT$WRAPPING.set(false);
            wrapped.finish();
        }
    }

    /** Where its feet are drawn, from the camera: on a tilted deck that is not where the entity is. */
    @Unique
    private static Vector3d voidcraft$feet(Entity entity, double x, double y, double z, float partialTick) {
        CrewGravityClient.AvatarPose deck = CrewGravityAvatar.current(entity);
        return deck == null ? new Vector3d(x, y, z) : new Vector3d(deck.feet()).add(
                x - Mth.lerp(partialTick, entity.xOld, entity.getX()),
                y - Mth.lerp(partialTick, entity.yOld, entity.getY()),
                z - Mth.lerp(partialTick, entity.zOld, entity.getZ()));
    }
}
