package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityAvatar;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Deck pose only inside vanilla's pushed model stack: all layers follow, no entity fields are changed. */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererGravityMixin {

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V",
                    shift = At.Shift.AFTER))
    private void voidcraft$deckOrigin(LivingEntity entity, float yaw, float partialTick, PoseStack poses,
            MultiBufferSource buffers, int light, CallbackInfo callback) {
        CrewGravityClient.AvatarPose pose = CrewGravityAvatar.current(entity);
        if (pose == null) {
            return;
        }
        // LevelRenderer interpolates xOld/yOld/zOld, not Camera.setup's xo/yo/zo. Replace that visual base with
        // the interpolated ship feet. The simulated entity base is one WORLD eye-height below the held eye.
        EntityRenderer<? super LivingEntity> renderer = Minecraft.getInstance().getEntityRenderDispatcher()
                .getRenderer(entity);
        Vec3 offset = renderer.getRenderOffset(entity, partialTick);
        Vector3d deckOffset = pose.rotation().transform(new Vector3d(offset.x, offset.y, offset.z))
                .sub(offset.x, offset.y, offset.z);
        poses.translate(pose.feet().x - Mth.lerp(partialTick, entity.xOld, entity.getX()) + deckOffset.x,
                pose.feet().y - Mth.lerp(partialTick, entity.yOld, entity.getY()) + deckOffset.y,
                pose.feet().z - Mth.lerp(partialTick, entity.zOld, entity.getZ()) + deckOffset.z);
        poses.mulPose(new Quaternionf(pose.rotation()));
    }

    @ModifyExpressionValue(method = "render(Lnet/minecraft/world/entity/LivingEntity;FF"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = {@At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;rotLerp(FFF)F", ordinal = 0),
                    @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;rotLerp(FFF)F", ordinal = 1)})
    private float voidcraft$deckYaw(float vanilla, LivingEntity entity, float yaw, float partialTick, PoseStack poses,
            MultiBufferSource buffers, int light) {
        CrewGravityClient.AvatarPose pose = CrewGravityAvatar.current(entity);
        return pose == null ? vanilla : pose.yaw();
    }

    @ModifyExpressionValue(method = "render(Lnet/minecraft/world/entity/LivingEntity;FF"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;lerp(FFF)F", ordinal = 0))
    private float voidcraft$deckPitch(float vanilla, LivingEntity entity, float yaw, float partialTick,
            PoseStack poses, MultiBufferSource buffers, int light) {
        CrewGravityClient.AvatarPose pose = CrewGravityAvatar.current(entity);
        return pose == null ? vanilla : pose.pitch();
    }
}
