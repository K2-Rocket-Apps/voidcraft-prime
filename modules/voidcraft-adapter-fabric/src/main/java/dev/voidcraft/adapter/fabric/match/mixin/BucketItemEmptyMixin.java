package dev.voidcraft.adapter.fabric.match.mixin;

import dev.voidcraft.adapter.fabric.match.MatchBlockGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Refuses pouring a bucket's fluid onto a match ship or into a match's arena (Issue #314, ADR-0123 D5), by a player
 * or by a dispenser, at every position the bucket tries, including the neighbour it falls back to.
 */
@Mixin(BucketItem.class)
abstract class BucketItemEmptyMixin {

    @Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true)
    private void voidcraft$guardMatchBlocks(Player player, Level level, BlockPos pos, BlockHitResult hit,
            CallbackInfoReturnable<Boolean> callback) {
        if (MatchBlockGuard.guarded(level, pos)) {
            MatchBlockGuard.tell(player);
            callback.setReturnValue(false);
            return;
        }
        if (dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.refuses(player, level, pos)) {
            dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.tell(player);
            callback.setReturnValue(false);
        }
    }
}
