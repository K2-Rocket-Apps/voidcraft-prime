package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.model.planet.PlanetSky;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The Sun at its own size over each planet surface, and no Earth moon there ({@link PlanetSky}). Minecraft draws both
 * as squares of a fixed half width; only those two numbers are scaled, and by 1 in every other world.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererPlanetSkyMixin {

    @Shadow
    @Nullable
    private ClientLevel level;

    @ModifyExpressionValue(method = "renderSky", at = @At(value = "CONSTANT", args = "floatValue=30.0"))
    private float voidcraft$sunFromHere(float halfWidth) {
        return level == null ? halfWidth : (float) (halfWidth * PlanetSky.sunScale(voidcraft$world()));
    }

    @ModifyExpressionValue(method = "renderSky", at = @At(value = "CONSTANT", args = "floatValue=20.0"))
    private float voidcraft$moonFromHere(float halfWidth) {
        return level == null ? halfWidth : (float) (halfWidth * PlanetSky.moonScale(voidcraft$world()));
    }

    private DimensionKey voidcraft$world() {
        ResourceLocation id = level.dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }
}
