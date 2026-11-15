package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.voidcraft.adapter.fabric.client.appearance.AppearanceRegion;
import dev.voidcraft.adapter.fabric.client.appearance.RegionWindow;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The appearance tool's whole effect on the world: the chunk mesher's region answers a restyled cell with the
 * state it should look like. Every read the mesher makes goes through here, the cell's own model and its
 * neighbours' face culling and ambient occlusion alike, so a restyled block is drawn exactly as the block it looks
 * like would be. Nothing else reads a region, so collision, hitboxes, block entities and every simulation keep
 * seeing the real block. A Valkyrien Skies ship's chunks are meshed by the same dispatcher through the same region,
 * so a ship's restyled hull flies with her.
 */
@Mixin(RenderChunkRegion.class)
abstract class RenderChunkRegionAppearanceMixin implements AppearanceRegion {

    @Shadow
    @Final
    private int centerX;

    @Shadow
    @Final
    private int centerZ;

    @Unique
    private RegionWindow voidcraft$window;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void voidcraft$captureAppearances(CallbackInfo callback) {
        voidcraft$window = RegionWindow.capture(centerX, centerZ);
    }

    @ModifyReturnValue(method = "getBlockState", at = @At("RETURN"))
    private BlockState voidcraft$wearAppearance(BlockState real, @Local(argsOnly = true) BlockPos pos) {
        RegionWindow window = voidcraft$window;
        return window == null ? real : window.drawn(pos, real);
    }

    @Override
    public boolean voidcraft$restyled(BlockPos pos) {
        RegionWindow window = voidcraft$window;
        return window != null && window.restyled(pos);
    }
}
