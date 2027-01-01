package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells {@link CoreShaders} that a new load of the shaders begins. */
@Mixin(GameRenderer.class)
abstract class GameRendererShaderLoadMixin {

    @Inject(method = "reloadShaders", at = @At("HEAD"))
    private void voidcraft$shadersLoad(CallbackInfo info) {
        CoreShaders.loading();
    }
}
