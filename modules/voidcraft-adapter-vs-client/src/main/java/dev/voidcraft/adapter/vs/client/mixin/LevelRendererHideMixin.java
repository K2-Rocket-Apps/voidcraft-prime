package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0148 D11: nothing of a camouflaged or cloaked ship's blocks reaches a player outside her through the level
 * renderer's own block effects: the crack overlay of a block being mined (by her crew, or by an outsider whose click
 * met one of her unseen blocks), and the particles and sound of a block broken on her ({@code levelEvent} 2001).
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererHideMixin {

    /** Vanilla's level event for a block broken: its particles and its break sound. */
    private static final int BLOCK_BROKEN = 2001;

    @Inject(method = "destroyBlockProgress", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCrackOnStealthedShip(int breaker, BlockPos pos, int progress, CallbackInfo callback) {
        if (VsShipHide.hidesBlock(Minecraft.getInstance().level, pos)) {
            callback.cancel();
        }
    }

    @Inject(method = "levelEvent", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noBreakEffectOnStealthedShip(int type, BlockPos pos, int data, CallbackInfo callback) {
        if (type == BLOCK_BROKEN && VsShipHide.hidesBlock(Minecraft.getInstance().level, pos)) {
            callback.cancel();
        }
    }
}
