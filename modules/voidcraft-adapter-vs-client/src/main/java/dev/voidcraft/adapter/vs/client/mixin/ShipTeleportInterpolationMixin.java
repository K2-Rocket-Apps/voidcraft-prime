package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;

/** Issue #791: snap discontinuities in the default client interpolation of Valkyrien Skies 2.4.11. */
@Mixin(targets = "org.valkyrienskies.core.impl.shadow.Eg", remap = false)
public abstract class ShipTeleportInterpolationMixin {

    @Unique
    private static final String TRANSFORM = "Lorg/valkyrienskies/core/api/ships/properties/ShipTransform;";

    @Unique
    private static final double JUMP_DISTANCE_SQUARED =
            VsClientDragGuard.TELEPORT_METRES * VsClientDragGuard.TELEPORT_METRES;

    @Inject(method = "a(" + TRANSFORM + TRANSFORM + TRANSFORM + ")" + TRANSFORM,
            at = @At("HEAD"), cancellable = true)
    private static void voidcraft$snapNetworkJump(ShipTransform previous, ShipTransform current, ShipTransform network,
            CallbackInfoReturnable<ShipTransform> result) {
        voidcraft$snapJump(current, network, result);
    }

    @Inject(method = "a(" + TRANSFORM + TRANSFORM + "D)" + TRANSFORM, at = @At("HEAD"), cancellable = true)
    private static void voidcraft$snapRenderJump(ShipTransform previous, ShipTransform current, double partialTick,
            CallbackInfoReturnable<ShipTransform> result) {
        voidcraft$snapJump(previous, current, result);
    }

    @Unique
    private static void voidcraft$snapJump(ShipTransform before, ShipTransform after,
            CallbackInfoReturnable<ShipTransform> result) {
        if (before.getPosition().distanceSquared(after.getPosition()) > JUMP_DISTANCE_SQUARED) {
            result.setReturnValue(after);
        }
    }
}
