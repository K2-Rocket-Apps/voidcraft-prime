package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * ADR-0126 D3: the space dimension keeps a forced-bright lightmap, so hulls stay readable with no sky light, but not
 * the green cast vanilla gives a forced-bright lightmap (it was made for the End's sky). In
 * {@code voidcraft:space} only,
 * the green channel of that blend is left at one: every other dimension is untouched.
 */
@Mixin(LightTexture.class)
public abstract class LightTextureSpaceTintMixin {

    @ModifyConstant(method = "updateLightTexture", constant = @Constant(floatValue = 1.12F))
    private float voidcraft$neutralSpaceLight(float green) {
        Minecraft client = Minecraft.getInstance();
        return client.level != null && client.level.dimension().equals(SpaceDimension.LEVEL) ? 1.0F : green;
    }
}
