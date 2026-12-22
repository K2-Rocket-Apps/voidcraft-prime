package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsCrossingHold;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0170: the chunks of a hull a planet crossing holds still do not tick. These two questions are the only gates
 * vanilla asks before it ticks a chunk's weather and growth, its block entities, its block events and its scheduled
 * block and fluid ticks. What is not ticked stays queued, so nothing is lost when she is handed back.
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelCrossingHoldMixin {

    @Inject(method = "shouldTickBlocksAt(J)Z", at = @At("HEAD"), cancellable = true)
    private void voidcraft$waitForTheCrossing(long chunk, CallbackInfoReturnable<Boolean> callback) {
        if (VsCrossingHold.holds((ServerLevel) (Object) this, chunk)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "isPositionTickingWithEntitiesLoaded(J)Z", at = @At("HEAD"), cancellable = true)
    private void voidcraft$holdScheduledTicks(long chunk, CallbackInfoReturnable<Boolean> callback) {
        if (VsCrossingHold.holds((ServerLevel) (Object) this, chunk)) {
            callback.setReturnValue(false);
        }
    }
}
