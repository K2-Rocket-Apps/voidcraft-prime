package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.space.SpaceFog;
import dev.voidcraft.adapter.fabric.client.terrain.TerrainLodPass;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FogRenderer.class)
public abstract class FogRendererTerrainLodMixin {
    @Inject(method = "setupFog", at = @At("RETURN"))
    private static void voidcraft$distantTerrainFog(Camera camera, FogRenderer.FogMode mode,
            float distance, boolean thickFog, float partialTick, CallbackInfo ci) {
        if (mode == FogRenderer.FogMode.FOG_TERRAIN) {
            TerrainLodPass.extendFog(camera, thickFog);
            SpaceFog.clear(camera, thickFog);
        }
    }
}
