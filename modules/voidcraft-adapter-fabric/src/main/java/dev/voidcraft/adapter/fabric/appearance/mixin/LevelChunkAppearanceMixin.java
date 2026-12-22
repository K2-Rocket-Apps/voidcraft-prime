package dev.voidcraft.adapter.fabric.appearance.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.fabric.appearance.AppearanceService;
import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Drops a restyled cell's record when its block is replaced by a different one, so a new block never inherits
 * another block's appearance. A {@link ModifyReturnValue} allocates nothing on this hot path, and a chunk with no
 * restyled cell answers with one attachment lookup.
 */
@Mixin(LevelChunk.class)
abstract class LevelChunkAppearanceMixin {

    @ModifyReturnValue(
            method = "setBlockState(Lnet/minecraft/core/BlockPos;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;Z)"
                    + "Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("RETURN"))
    private BlockState voidcraft$dropStaleAppearance(BlockState previous,
            @Local(argsOnly = true) BlockPos pos, @Local(argsOnly = true) BlockState now) {
        if (previous != null) {
            var chunk = (LevelChunk) (Object) this;
            AppearanceService.onBlockChanged(chunk, pos, now);
            if (previous.getBlock() != now.getBlock()) {
                IntegratedTerrainSnapshot.blockChanged(chunk, pos);
            }
        }
        return previous;
    }
}
