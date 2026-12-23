package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.voidcraft.adapter.vs.VsWeatherHeight;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * No rain above the clouds, where none is drawn ({@link VsWeatherHeight}). Minecraft asks this one question whenever
 * rain does something to a place: it puts out burning players, campfires and fires, soaks wolves, hurts endermen and
 * lets a trident fly.
 *
 * <p>The height is asked for only once Minecraft has found rain there.
 */
@Mixin(Level.class)
abstract class LevelRainHeightMixin {

    @ModifyReturnValue(method = "isRainingAt", at = @At("RETURN"))
    private boolean voidcraft$rainUnderTheClouds(boolean raining, BlockPos pos) {
        return raining && VsWeatherHeight.underTheClouds((Level) (Object) this, pos);
    }
}
