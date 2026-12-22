package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Issue #43, ADR-0171 Amendment 8: a warping ship's rooms sink into the dark so that the bore lights them. The light
 * map is written afresh by the game every tick; each texel is dimmed as it is written, and with no warp it is the very
 * number the game chose, so nothing has to be put back.
 */
@Mixin(LightTexture.class)
public abstract class LightTextureWarpMixin {

    @ModifyArg(method = "updateLightTexture", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/NativeImage;setPixelRGBA(III)V"), index = 2)
    private int voidcraft$sinkForWarp(int block, int sky, int colour) {
        return WarpClient.lightTexel(block, sky, colour);
    }
}
