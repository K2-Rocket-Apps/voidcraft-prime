package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079 Amendment 6: a player saved in artificial gravity comes back to the same place on the ship's deck, wherever
 * she is by then. The priority puts both halves after Valkyrien Skies' own.
 */
@Mixin(value = ServerPlayer.class, priority = 1100)
abstract class ServerPlayerDeckPositionMixin {

    @Inject(method = "addAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$saveTheirPlaceOnDeck(CompoundTag tag, CallbackInfo callback) {
        VsHeldCrew.save((ServerPlayer) (Object) this, tag);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"))
    private void voidcraft$standThemOnDeckAgain(CompoundTag tag, CallbackInfo callback) {
        VsHeldCrew.load((ServerPlayer) (Object) this, tag);
    }
}
