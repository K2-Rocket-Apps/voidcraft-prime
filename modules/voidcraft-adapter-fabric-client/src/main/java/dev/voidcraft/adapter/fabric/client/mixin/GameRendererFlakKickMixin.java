package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.audio.CollisionAudioClient;
import dev.voidcraft.adapter.fabric.client.weapon.FlakTurretClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #716, Stage 6: the flak cannon's camera kick and impact shake, applied where vanilla applies its own hurt
 * tilt, so it moves the world view and never the HUD. {@code FlakCameraKick} decides the angles; a viewer who
 * asked for reduced motion gets none and one who asked for reduced shake a quarter.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererFlakKickMixin {

    @com.llamalad7.mixinextras.injector.v2.WrapWithCondition(method = "renderItemInHand",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/GameRenderer;bobView"
                            + "(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private boolean voidcraft$axHandBob(GameRenderer renderer, PoseStack poses, float delta) {
        return !dev.voidcraft.adapter.fabric.client.personal.PersonalWeaponAnimation.axInHand();
    }

    // Vanilla returns early when the player is unhurt. Each exit runs exactly once.
    @Inject(method = "bobHurt", at = @At("RETURN"))
    private void voidcraft$flakKick(PoseStack pose, float partialTick, CallbackInfo info) {
        dev.voidcraft.adapter.fabric.client.personal.AxEffects.shake(pose, partialTick);
        FlakTurretClient.applyCameraKick(pose, partialTick);
        // Issue #684 (E2): a crash's shake, from what this player felt after the dampers.
        CollisionAudioClient.applyShake(pose, partialTick);
        // The warp's shake: the bow drawn, the snap, the sway under warp and the catch at the drop-out.
        dev.voidcraft.adapter.fabric.client.warp.WarpClient.applyShake(pose, partialTick);
    }
}
