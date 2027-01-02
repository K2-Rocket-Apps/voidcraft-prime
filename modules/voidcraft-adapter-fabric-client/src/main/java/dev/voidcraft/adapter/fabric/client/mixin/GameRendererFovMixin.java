package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.fighter.FighterView;
import dev.voidcraft.adapter.fabric.client.personal.PersonalOptics;
import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reads the world's field of view as {@code GameRenderer.getFov} returns it, and applies the Tactical
 * view's zoom and a phaser's scope to it (see {@link PlayerViewFov}, {@link PersonalOptics}). Only the
 * world's own call is touched: the call that sizes the first-person hand passes
 * {@code useFovSetting = false} and is left alone.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererFovMixin {

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void voidcraft$zoomedWorldFov(
            Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Double> answer) {
        if (!useFovSetting) {
            // The hand pass: recorded so a beam can leave the weapon it draws (it narrows under water).
            PersonalOptics.recordHandFov(answer.getReturnValueD());
            return;
        }
        double decided = answer.getReturnValueD();
        double rendered = PlayerViewFov.apply(
                dev.voidcraft.adapter.fabric.client.tractor.look.TractorCamera.fov(
                        dev.voidcraft.adapter.fabric.client.warp.WarpCamera.fov(
                                PersonalOptics.applyFov(decided, partialTick))));
        rendered = FighterView.fov(rendered);
        if (rendered != decided) {
            answer.setReturnValue(rendered);
        }
    }

    @ModifyConstant(method = "getProjectionMatrix", constant = @Constant(floatValue = 0.05F))
    private float voidcraft$beginTheWarpViewFurtherOut(float near) {
        return dev.voidcraft.adapter.fabric.client.warp.WarpLight.near(near);
    }
}
