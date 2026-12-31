package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.defense.HullFieldRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #600: every block this client is told has changed (the path vanilla's own chunk re-mesh follows) marks the hull
 * skin over it for a rebuild, so damage holes, repairs and opened or closed doors reach the drawn exterior as they
 * reach the server's shell, rather than on a timer. The hook only marks; the rebuild is bounded by the renderer.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelHullSkinMixin {

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void voidcraft$hullSkinChanged(BlockPos pos, BlockState before, BlockState after, int flags,
            CallbackInfo callback) {
        if (before != after) {
            HullFieldRenderer.blockChanged(pos, before, after);
            dev.voidcraft.adapter.fabric.client.warp.WarpClient.blockChanged(pos);
        }
    }
}
