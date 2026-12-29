package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.warp.WarpHold;
import net.minecraft.client.Camera;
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
 *
 * <p>Task #34 (ADR-0099): while the Helm's chase camera is this frame's camera, the view is the chase camera's own
 * and is not turned with the ship, and the player's first-person hand is not drawn across it.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererGravityMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    /** The ship rotation the terrain was last culled for, while a field holds the player. */
    private static final Quaternionf VOIDCRAFT$CULLED_FOR = new Quaternionf();
    /** cos(1 degree): her rotation has turned 2 degrees since the last cull, vanilla's own step. */
    private static final float VOIDCRAFT$TURNED = 0.99985f;

    @Inject(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/systems/RenderSystem;setInverseViewRotationMatrix"
                            + "(Lorg/joml/Matrix3f;)V",
                    shift = At.Shift.AFTER))
    private void voidcraft$turnTheViewWithTheShip(float partialTick, long finishNanos, PoseStack poseStack,
            CallbackInfo callback) {
        if (HelmFlightView.chasing()) {
            // The chase camera follows her heading in world space already; turned again, she left the frame.
            return;
        }
        WarpHold.viewShipRotation().or(() -> CrewGravityClient.viewShipRotation(minecraft.getCameraEntity()))
                .ifPresent(ship -> {
            Quaternionf rotation = new Quaternionf((float) ship.x(), (float) ship.y(), (float) ship.z(),
                    (float) ship.w());
            if (Math.abs(rotation.dot(VOIDCRAFT$CULLED_FOR)) < VOIDCRAFT$TURNED) {
                // She turned under a still mouse: the camera's own angles did not, so vanilla will not
                // re-cull, and sections turning into view would stay undrawn.
                ((LevelRendererAccessor) minecraft.levelRenderer).voidcraft$needsFrustumUpdate().set(true);
                VOIDCRAFT$CULLED_FOR.set(rotation);
            }
            poseStack.mulPose(new Quaternionf(rotation).conjugate());
            Matrix3f inverse = new Matrix3f(poseStack.last().normal());
            inverse.invert();
            RenderSystem.setInverseViewRotationMatrix(inverse);
        });
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noHandBehindTheShip(PoseStack poseStack, Camera camera, float partialTick,
            CallbackInfo callback) {
        if (HelmFlightView.chasing()) {
            callback.cancel();
        }
    }
}
