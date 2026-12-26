package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import dev.voidcraft.adapter.vs.VsCrossingHold;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Coalesces successful server block mutations into the Ship API structure listener path, and refuses the ones aimed at
 * a hull a planet crossing holds still (ADR-0170): her blocks are counted on both sides of the move and must agree.
 */
@Mixin(Level.class)
abstract class LevelBlockChangeMixin {

    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"), cancellable = true)
    private void voidcraft$keepACrossingHullWhole(BlockPos position, BlockState state, int flags, int recursionLeft,
            CallbackInfoReturnable<Boolean> callback) {
        if (VsCrossingHold.holds((Level) (Object) this, position)) {
            callback.setReturnValue(false);
        }
    }

    /** Vanilla drops a broken block's items before it takes the block away: refused whole, or it would be copied. */
    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"), cancellable = true)
    private void voidcraft$breakNothingOnACrossingHull(BlockPos position, boolean drops, Entity breaker,
            int recursionLeft, CallbackInfoReturnable<Boolean> callback) {
        if (VsCrossingHold.holds((Level) (Object) this, position)) {
            callback.setReturnValue(false);
        }
    }

    @WrapOperation(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;"
                    + "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)"
                    + "Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState voidcraft$captureReplacement(LevelChunk chunk, BlockPos pos, BlockState state, boolean moving,
            Operation<BlockState> original, @Share("replacedType") LocalBooleanRef replacedType) {
        BlockState previous = original.call(chunk, pos, state, moving);
        replacedType.set(previous != null && previous.getBlock() != state.getBlock());
        return previous;
    }

    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("RETURN"))
    private void voidcraft$observeBlockChange(
            BlockPos position,
            BlockState state,
            int flags,
            int recursionLeft,
            CallbackInfoReturnable<Boolean> callback,
            @Share("replacedType") LocalBooleanRef replacedType) {
        if (callback.getReturnValueZ() && (Object) this instanceof ServerLevel serverLevel) {
            VsShipAdapter.observeAuthoredBlockChange(serverLevel, position, replacedType.get());
        }
    }
}
