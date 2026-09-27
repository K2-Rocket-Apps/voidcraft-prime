package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While a secondary world render is running, "the main render target" is the target that pass draws
 * into.
 *
 * <p>{@code LevelRenderer.renderLevel} rebinds {@code Minecraft.getMainRenderTarget()} at several
 * points (after clearing the entity-outline target, after the item-entity copy, around the
 * translucent and weather layers), and so do the render-state shards the layers set up. During the
 * viewscreen's nested pass every one of those rebinds put Minecraft's real framebuffer back — with
 * the window's viewport — so entities, block entities, translucent terrain, particles, clouds and
 * every Voidcraft effect drawn from the hull camera were painted over the player's own image. This is
 * the one answer every such caller asks for, so it is corrected at the one method they all ask.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMainTargetMixin {

    @Inject(method = "getMainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void voidcraft$secondaryPassTarget(CallbackInfoReturnable<RenderTarget> answer) {
        RenderTarget secondary = RenderPass.secondaryTarget();
        if (secondary != null) {
            answer.setReturnValue(secondary);
        }
    }
}
