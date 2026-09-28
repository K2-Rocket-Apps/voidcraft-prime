package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: the view matrix of a held player. Vanilla has just turned the view by the camera's
 * angles, which {@link CameraGravityMixin} set to the look in the ship's frame; this turns it on by
 * the inverse of the ship's rotation, so the deck is level on screen and the world tilts past it,
 * and re-publishes the inverse view rotation the sky and particles read.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererGravityMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;setInverseViewRotationMatrix"
                            + "(Lorg/joml/Matrix3f;)V",
                    shift = At.Shift.AFTER))
    private void voidcraft$turnTheViewWithTheShip(float partialTick, long finishNanos, PoseStack poseStack,
            CallbackInfo callback) {
        CrewGravityClient.viewShipRotation(minecraft.getCameraEntity()).ifPresent(ship -> {
            poseStack.mulPose(new Quaternionf((float) ship.x(), (float) ship.y(), (float) ship.z(), (float) ship.w())
                    .conjugate());
            Matrix3f inverse = new Matrix3f(poseStack.last().normal());
            inverse.invert();
            RenderSystem.setInverseViewRotationMatrix(inverse);
        });
    }
}
