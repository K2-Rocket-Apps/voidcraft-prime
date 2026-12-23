package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererTerrainLodMixin {
    // Mounted cameras can replace the vanilla frustum projection before LevelRenderer receives it.
    @Inject(method = "prepareCullFrustum", at = @At("HEAD"))
    private void voidcraft$extendCullFrustum(PoseStack poses, Vec3 eye, Matrix4f projection, CallbackInfo ci) {
        TerrainLodPass.extendProjection(projection, Minecraft.getInstance().gameRenderer.getMainCamera(), eye.y);
    }
}
