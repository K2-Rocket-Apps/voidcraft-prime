package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keep the main and secondary world passes independent. In the secondary pass omit these two effects.
 *
 * <ul>
 *   <li><b>Entity outlines.</b> {@code shouldShowEntityOutlines} is true in every world with the
 *       outline shader loaded, and when it is, {@code renderLevel} clears the window-sized outline
 *       target and rebinds the main framebuffer before drawing entities. A glowing-entity outline is
 *       the player's own HUD cue; a hull camera has no business compositing one, and the outline chain
 *       is sized to the window, not to a viewscreen target.</li>
 *   <li><b>Clouds.</b> The cloud mesh is rebuilt whenever the camera's cloud cell changes, and its
 *       cached cell, colour and buffer are shared by every pass. A hull camera tens of metres from
 *       the player moved that cell back and forth every frame, rebuilding the mesh twice per frame
 *       and handing the main view clouds built for the other camera. A viewscreen shows no clouds
 *       instead.</li>
 * </ul>
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererSecondaryPassMixin {

    @Unique
    private static final boolean voidcraft$vanillaLayers = !FabricLoader.getInstance().isModLoaded("sodium")
            && !FabricLoader.getInstance().isModLoaded("iris");

    // Tactical covers the whole window except on CAMERA. Keep terrain updates and world render
    // events running so the inset can still request the real secondary pass with its own frustum.
    @Inject(method = "renderChunkLayer", at = @At("HEAD"), cancellable = true)
    private void voidcraft$opaqueTacticalLayer(CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        if (voidcraft$vanillaLayers && client.screen instanceof TacticalHoloScreen
                && TacticalHoloScreen.coversTerrain(client.screen, RenderPass.secondary(),
                        client.getOverlay() != null)) {
            callback.cancel();
        }
    }

    @Inject(method = "shouldShowEntityOutlines", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noOutlinesInSecondaryPass(CallbackInfoReturnable<Boolean> answer) {
        if (RenderPass.secondary()) {
            answer.setReturnValue(false);
        }
    }

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCloudsInSecondaryPass(
            PoseStack poses, Matrix4f projection, float partialTick, double cameraX, double cameraY, double cameraZ,
            CallbackInfo callback) {
        if (RenderPass.secondary()) {
            callback.cancel();
        }
    }
}
