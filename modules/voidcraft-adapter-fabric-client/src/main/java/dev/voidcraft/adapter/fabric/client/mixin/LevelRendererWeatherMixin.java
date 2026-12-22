package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.model.planet.WorldWeather;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Rain and snow thin out with height and stop above the clouds ({@link WorldWeather}). Minecraft draws them round the
 * camera at any height, so a ship climbing out of a storm flew through snow all the way to space.
 *
 * <p>Only the rain level the two drawing methods read is scaled, by the height of the camera they draw for: the falling
 * streaks, and the splashes and sound where they land. At zero both return at once, as in clear weather, so nothing
 * above the clouds looks up what is under it either.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererWeatherMixin {

    @Shadow
    @Nullable
    private ClientLevel level;

    @ModifyExpressionValue(method = "renderSnowAndRain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float voidcraft$fallingAtThisHeight(float rain, @Local(argsOnly = true, ordinal = 1) double cameraY) {
        return voidcraft$rainAt(rain, cameraY);
    }

    @ModifyExpressionValue(method = "tickRain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float voidcraft$landingAtThisHeight(float rain, @Local(argsOnly = true) Camera camera) {
        return voidcraft$rainAt(rain, camera.getPosition().y);
    }

    private float voidcraft$rainAt(float rain, double cameraY) {
        if (rain <= 0.0f || level == null) {
            return rain;
        }
        ResourceLocation id = level.dimension().location();
        return (float) (rain * WorldWeather.strength(new DimensionKey(id.getNamespace(), id.getPath()), cameraY,
                level.getMaxBuildHeight()));
    }
}
