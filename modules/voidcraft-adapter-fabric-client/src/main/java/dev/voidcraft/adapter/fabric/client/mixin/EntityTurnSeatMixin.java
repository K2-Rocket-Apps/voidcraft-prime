package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0126 D6: in mouse flight the seated pilot's mouse moves the virtual stick, not their head; holding free look
 * gives the head back.
 */
@Mixin(Entity.class)
public abstract class EntityTurnSeatMixin {

    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void voidcraft$mouseFlies(double yawDelta, double pitchDelta, CallbackInfo callback) {
        Entity self = (Entity) (Object) this;
        if (self == Minecraft.getInstance().player && SeatInput.turned(yawDelta, pitchDelta)) {
            callback.cancel();
        }
    }
}
