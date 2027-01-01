package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsWeatherColumns;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Inside a {@code tickChunk}'s weather read only, a column whose chunk is not loaded now is answered covered instead
 * of waited for ({@link VsWeatherColumns}). Everywhere else {@code getHeight} is vanilla's.
 */
@Mixin(Level.class)
abstract class LevelWeatherColumnMixin {

    @Inject(method = "getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at = @At("HEAD"),
            cancellable = true)
    private void voidcraft$waitForNoWeatherColumn(Heightmap.Types types, int x, int z,
            CallbackInfoReturnable<Integer> callback) {
        if (!VsWeatherColumns.reading() || !((Object) this instanceof ServerLevel level)
                || !VsWeatherColumns.insideTheWorld(x, z)) {
            return;
        }
        if (level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(z)) == null) {
            callback.setReturnValue(VsWeatherColumns.covered(level.getMaxBuildHeight(), x, z));
        }
    }
}
