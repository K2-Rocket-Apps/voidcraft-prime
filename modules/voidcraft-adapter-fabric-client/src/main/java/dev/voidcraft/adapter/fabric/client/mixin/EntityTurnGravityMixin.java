package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: a held player's mouse turns their look within the ship's frame, so the deck stays
 * level under them however the ship is turned.
 */
@Mixin(Entity.class)
public abstract class EntityTurnGravityMixin {

    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void voidcraft$turnInShipGravity(double yawDelta, double pitchDelta, CallbackInfo callback) {
        if (FighterPilot.mouseTurn((Entity) (Object) this, yawDelta, pitchDelta)
                || FighterFlightInput.mouseTurn((Entity) (Object) this, yawDelta, pitchDelta)) {
            callback.cancel();
            return;
        }
        if (CrewGravityClient.turn((Entity) (Object) this, yawDelta, pitchDelta)) {
            callback.cancel();
        }
    }
}
