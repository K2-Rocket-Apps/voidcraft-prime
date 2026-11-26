package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityAvatar;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Selects world entity rendering, excluding inventory paper dolls and first-person hands. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererGravityAvatarMixin {

    @WrapOperation(method = "renderEntity",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;render"
                    + "(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void voidcraft$localAvatar(EntityRenderDispatcher dispatcher, Entity entity, double x, double y,
            double z, float yaw, float partialTick, PoseStack poses, MultiBufferSource buffers, int light,
            Operation<Void> original) {
        CrewGravityAvatar.draw(entity, partialTick,
                () -> original.call(dispatcher, entity, x, y, z, yaw, partialTick, poses, buffers, light));
    }
}
