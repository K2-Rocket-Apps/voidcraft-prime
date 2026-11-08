package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.AssemblerAttribution;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Closes the assembler bracket. The id snapshot is taken earlier, in the block-use callback, because the
 * assembler creates its ship before this method runs.
 */
@Mixin(Item.class)
abstract class AssemblerAttributionMixin {

    @Inject(method = "useOn", at = @At("RETURN"))
    private void voidcraft$afterAssembler(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        AssemblerAttribution.end(context.getPlayer(), (Item) (Object) this);
    }
}
