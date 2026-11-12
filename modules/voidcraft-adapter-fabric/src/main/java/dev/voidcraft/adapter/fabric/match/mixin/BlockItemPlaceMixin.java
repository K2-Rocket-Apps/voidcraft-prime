package dev.voidcraft.adapter.fabric.match.mixin;

import dev.voidcraft.adapter.fabric.match.MatchBlockGuard;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Refuses a block item's placement onto a match ship or into a match's arena (Issue #314, ADR-0123 D5), judged where
 * the block would really go. Placement runs only after the clicked block's own use has declined the click, so a
 * player holding plating can still open a console, a door or a turbolift.
 */
@Mixin(BlockItem.class)
abstract class BlockItemPlaceMixin {

    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void voidcraft$guardMatchBlocks(BlockPlaceContext context,
            CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide()) {
            return;
        }
        BlockItem item = (BlockItem) (Object) this;
        BlockPlaceContext actual = item.updatePlacementContext(context);
        if (actual != null && (MatchBlockGuard.refusesPlacement(actual.getLevel(), actual.getClickedPos(), item)
                || dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.refusesPlacement(context.getPlayer(),
                        actual.getLevel(), actual.getClickedPos(), item))) {
            if (MatchBlockGuard.refusesPlacement(actual.getLevel(), actual.getClickedPos(), item)) {
                MatchBlockGuard.tell(context.getPlayer());
            } else {
                dev.voidcraft.adapter.fabric.ownership.OwnedHullGuard.tell(context.getPlayer());
            }
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }
}
