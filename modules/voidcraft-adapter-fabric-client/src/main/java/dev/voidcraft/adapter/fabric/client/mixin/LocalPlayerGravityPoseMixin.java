package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #513: right after the local player's movement packet goes out, a player the field holds also reports
 * their feet in the ship's frame, so the server reads that report behind the world position it describes.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerGravityPoseMixin {

    @Inject(method = "sendPosition", at = @At("TAIL"))
    private void voidcraft$reportFeetInHerFrame(CallbackInfo callback) {
        CrewGravityClient.reportPose((LocalPlayer) (Object) this);
    }
}
