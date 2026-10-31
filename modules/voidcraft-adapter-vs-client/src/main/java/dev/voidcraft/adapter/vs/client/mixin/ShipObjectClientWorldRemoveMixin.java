package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.ships.VsClientShipRemovals;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.api.world.ClientShipWorld;

/**
 * ADR-0145: removing a ship this client does not hold is a no-op, so one such id no longer abandons the rest of a
 * removal batch ({@link VsClientShipRemovals}).
 *
 * <p>{@code removeShip(long)} is the one method Valkyrien Skies 2.4.11's client calls for each id of a
 * {@code PacketShipRemove}; it throws when the loaded-ship set has no such id, and {@code getAllShips()} is that same
 * set ({@code VsClientShipRemoveContractTest} checks both against the pinned jar). The class is named by string so no
 * implementation type is compiled against.
 */
@Mixin(targets = "org.valkyrienskies.core.impl.game.ships.ShipObjectClientWorld", remap = false)
public abstract class ShipObjectClientWorldRemoveMixin {

    @Inject(method = "removeShip(J)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void voidcraft$removeOnlyWhatIsHeld(long shipId, CallbackInfo callback) {
        boolean held = ((ClientShipWorld) (Object) this).getAllShips().getById(shipId) != null;
        if (!VsClientShipRemovals.apply(shipId, held)) {
            callback.cancel();
        }
    }
}
