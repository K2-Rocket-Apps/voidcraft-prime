package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.contact.ForceWindow;
import java.util.ArrayDeque;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.core.impl.game.ships.PhysShipImpl;

/** ADR-0182. The original Classic drain always runs. Only explicitly armed bodies participate. */
@Mixin(value = PhysShipImpl.class, remap = false)
public abstract class VsContactQueueMixin implements ForceWindow.Body {
    @Shadow @Final private ArrayDeque<Vector3dc> invForces;
    @Shadow @Final private ArrayDeque<Vector3dc> invTorques;
    @Shadow @Final private ArrayDeque<Vector3dc> rotForces;
    @Shadow @Final private ArrayDeque<Vector3dc> rotTorques;
    @Shadow @Final private ArrayDeque<Vector3dc> invPosForces;
    @Shadow @Final private ArrayDeque<Vector3dc> invPosPositions;
    @Shadow public abstract void applyQueuedForces();

    @Unique private ForceWindow.Slot voidcraft$contact;

    @Override
    public ForceWindow.Slot contactSlot() {
        if (voidcraft$contact == null) voidcraft$contact = new ForceWindow.Slot();
        return voidcraft$contact;
    }

    @Override
    public boolean queueEmpty() {
        return invForces.isEmpty() && invTorques.isEmpty() && rotForces.isEmpty()
                && rotTorques.isEmpty() && invPosForces.isEmpty() && invPosPositions.isEmpty();
    }

    @Override
    public void drainReaction() {
        if (!queueEmpty()) applyQueuedForces();
    }

    @Inject(method = "applyQueuedForces()V", at = @At("HEAD"), remap = false)
    private void voidcraft$beforeForces(CallbackInfo callback) {
        if (voidcraft$contact != null && voidcraft$contact.armed())
            voidcraft$contact.capture(invForces, invTorques, rotForces, rotTorques, invPosForces, invPosPositions);
    }

    @Inject(method = "applyQueuedForces()V", at = @At("RETURN"), remap = false)
    private void voidcraft$afterForces(CallbackInfo callback) {
        if (voidcraft$contact != null && voidcraft$contact.armed()) voidcraft$contact.drained();
    }
}
