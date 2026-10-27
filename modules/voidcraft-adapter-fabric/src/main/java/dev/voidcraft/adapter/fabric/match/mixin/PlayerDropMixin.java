package dev.voidcraft.adapter.fabric.match.mixin;

import dev.voidcraft.adapter.fabric.match.MatchItems;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps match items in the match (Issue #316, ADR-0143 D4). Every way a player lets go of a stack reaches this method:
 * the drop key, a click outside an open screen, and a death spilling the inventory. A match item is put back, or on
 * death is gone, and never becomes an item entity anyone could carry out of the arena.
 */
@Mixin(Player.class)
abstract class PlayerDropMixin {

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), cancellable = true)
    private void voidcraft$keepMatchItems(ItemStack stack, boolean around, boolean thrower,
            CallbackInfoReturnable<ItemEntity> callback) {
        if (MatchItems.refuseDrop((Player) (Object) this, stack)) {
            callback.setReturnValue(null);
        }
    }
}
