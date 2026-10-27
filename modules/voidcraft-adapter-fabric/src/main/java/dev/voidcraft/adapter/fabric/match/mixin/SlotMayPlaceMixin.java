package dev.voidcraft.adapter.fabric.match.mixin;

import dev.voidcraft.adapter.fabric.match.MatchItems;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps match items out of every container slot that is not the player's own inventory (Issue #316, ADR-0143 D4): a
 * chest, barrel, ender chest, hopper, crafting grid or anvil refuses a kit stack, by click, by shift-click and by drag,
 * because each of those asks the slot first. Slots whose class overrides {@code mayPlace} without asking the base
 * (shulker boxes, furnace fuel, brewing stands and the like) are not covered here; ADR-0143 names them.
 */
@Mixin(Slot.class)
abstract class SlotMayPlaceMixin {

    @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true)
    private void voidcraft$keepMatchItemsOut(ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        if (MatchItems.isMatchItem(stack) && !(((Slot) (Object) this).container instanceof Inventory)) {
            callback.setReturnValue(false);
        }
    }
}
