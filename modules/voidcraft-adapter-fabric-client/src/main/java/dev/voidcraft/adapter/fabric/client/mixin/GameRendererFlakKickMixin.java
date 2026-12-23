package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.audio.CollisionAudioClient;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.adapter.fabric.client.warp.WarpOutsideRenderer;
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
 *
 * <p>The game leaves {@code bobHurt} early for a player who is not being hurt at that moment, so the hook stands before
 * every return and not only the last. On its last line it ran for nobody but the wounded.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererFlakKickMixin {

    @Inject(method = "bobHurt", at = @At("RETURN"))
    private void voidcraft$flakKick(PoseStack pose, float partialTick, CallbackInfo info) {
        FlakTurretClient.applyCameraKick(pose, partialTick);
        // Issue #684 (E2): a crash's shake, from what this player felt after the dampers.
        CollisionAudioClient.applyShake(pose, partialTick);
        // Issue #43, ADR-0171 Amendment 9: a ship that goes to warp near by.
        WarpOutsideRenderer.shakeView(pose);
        // Issue #43, ADR-0171 Amendment 8: the warp's shake, as the crew aboard feel it.
        WarpClient.shakeView(pose);
    }
}
