package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.fighter.FighterPilot;
import dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0131 Amendment 1: a seated pilot's hands are on the stick and throttle, not held up in front of the canopy.
 * While the seat's first-person HUD is up the held item and arm are not drawn, so nothing but the cockpit stands
 * between the eye and the view.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererSeatHandMixin {

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noHandInTheCockpit(PoseStack poseStack, Camera camera, float partialTick,
            CallbackInfo callback) {
        if (SeatHoloRenderer.cockpitHud() || FighterPilot.active()) {
            callback.cancel();
        }
    }
}
