package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: while a ship's artificial gravity holds the local player, their tick of movement is
 * resolved in that ship's frame by {@link CrewGravityClient#travel} instead of vanilla travel.
 * ADR-0107: otherwise, in voidcraft:space, it is weightless drift.
 */
@Mixin(Player.class)
public abstract class PlayerTravelGravityMixin {

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void voidcraft$travelInShipGravity(Vec3 input, CallbackInfo callback) {
        if ((Object) this instanceof LocalPlayer local
                && (CrewGravityClient.travel(local, input)
                        || dev.voidcraft.adapter.fabric.client.space.WeightlessClient.travel(local, input))) {
            callback.cancel();
        }
    }
}
