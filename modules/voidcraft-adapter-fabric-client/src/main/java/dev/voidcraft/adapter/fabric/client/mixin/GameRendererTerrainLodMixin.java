package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public abstract class GameRendererTerrainLodMixin {
    @Shadow
    @Final
    private Camera mainCamera;

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;getProjectionMatrix(D)Lorg/joml/Matrix4f;"))
    private Matrix4f voidcraft$extendWorldProjection(GameRenderer renderer, double fov, Operation<Matrix4f> original) {
        Matrix4f projection = original.call(renderer, fov);
        var entity = Minecraft.getInstance().getCameraEntity();
        double y = entity == null ? mainCamera.getPosition().y : entity.getY();
        return TerrainLodPass.extendProjection(projection, mainCamera, y);
    }
}
