package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The final native use check must measure a held player on the deck, rather than compare their lagging world
 * position with the ship's current transform. The vanilla eight-metre bound and all other checks remain.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerPlayerHeldUseReachMixin {

    @WrapOperation(method = "handleUseItemOn", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;distanceToSqr(DDD)D"))
    private double voidcraft$heldUseDistance(ServerPlayer player, double x, double y, double z,
            Operation<Double> ordinaryDistance) {
        return VsShipAdapter.useItemDistanceSquared(player, x, y, z,
                () -> ordinaryDistance.call(player, x, y, z));
    }
}
