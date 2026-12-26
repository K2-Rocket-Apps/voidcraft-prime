package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ADR-0079 Amendment 6: what a player in artificial gravity drops, dying included, moves with the ship. */
@Mixin(value = Player.class, priority = 1100)
abstract class PlayerHeldCrewDropMixin {

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("RETURN"))
    private void voidcraft$carryWhatTheyDrop(ItemStack stack, boolean scatter, boolean thrown,
            CallbackInfoReturnable<ItemEntity> callback) {
        VsHeldCrew.dropped((Entity) (Object) this, callback.getReturnValue());
    }
}
