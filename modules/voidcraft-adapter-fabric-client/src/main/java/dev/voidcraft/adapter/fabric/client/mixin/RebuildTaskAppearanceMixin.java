package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.fabric.client.appearance.AppearanceRegion;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps a restyled block's own block entity on the mesh. The mesher decides whether to collect a cell's block
 * entity from the state the region hands it, which for a restyled cell is the appearance; without this a console
 * worn as plating would lose its screen. The region still holds the real block entity, so it is asked directly.
 */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask")
abstract class RebuildTaskAppearanceMixin {

    @ModifyExpressionValue(method = "compile",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;hasBlockEntity()Z"))
    private boolean voidcraft$keepRealBlockEntity(boolean drawnHasOne, @Local RenderChunkRegion region,
            @Local(ordinal = 2) BlockPos pos) {
        return drawnHasOne || ((AppearanceRegion) region).voidcraft$restyled(pos) && region.getBlockEntity(pos) != null;
    }

    /**
     * Keeps a restyled block's own fluid: a waterlogged stair worn as a full block still shows its water. The region's
     * fluid read goes to the chunk itself, so it is the real block's.
     */
    @ModifyExpressionValue(method = "compile",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;getFluidState()"
                            + "Lnet/minecraft/world/level/material/FluidState;"))
    private FluidState voidcraft$keepRealFluid(FluidState drawn, @Local RenderChunkRegion region,
            @Local(ordinal = 2) BlockPos pos) {
        return ((AppearanceRegion) region).voidcraft$restyled(pos) ? region.getFluidState(pos) : drawn;
    }
}
