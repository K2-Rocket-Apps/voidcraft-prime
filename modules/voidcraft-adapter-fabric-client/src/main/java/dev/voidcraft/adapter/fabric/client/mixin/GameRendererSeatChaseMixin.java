package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.fighter.FighterView;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.client.helm.ChaseCamera;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A seated pilot's chase view (ADR-0129 Amendment 2). Valkyrien Skies mounts the camera of a player riding anything in
 * a shipyard by wrapping {@code LevelRenderer.prepareCullFrustum} in {@code renderLevel}: it sets the camera up again
 * in the ship's frame and turns the view by the ship's rotation, after the camera's own setup has run, so the chase
 * pose {@link CameraGravityMixin} set is lost.
 *
 * <p>This wraps the same call at a lower priority than Valkyrien Skies' default, so it is applied first and runs
 * innermost: Valkyrien Skies' wrapper calls it with the mounted camera and view, and while the chase view is on it
 * puts the chase pose back, rebuilds the view rotation vanilla builds from the camera's angles (and the inverse the
 * sky and particles read), and culls from the chase camera's position. With the view off, or no wrapper outside it,
 * it passes the call through untouched. It names no Valkyrien Skies type.
 */
@Mixin(value = GameRenderer.class, priority = 900)
public abstract class GameRendererSeatChaseMixin {

    @Shadow
    @Final
    private Camera mainCamera;

    @WrapOperation(method = "renderLevel",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareCullFrustum"
                            + "(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;"
                            + "Lorg/joml/Matrix4f;)V"))
    private void voidcraft$seatChase(LevelRenderer levelRenderer, PoseStack poseStack, Vec3 position,
            Matrix4f projection, Operation<Void> original) {
        // The seated chase view; and the Helm flight view too, should a rider ever open it, since the mount would win
        // over it the same way.
        Optional<ChaseCamera.Pose> chase = HelmFlightView.resolvedCamera();
        if (chase.isEmpty()) {
            original.call(levelRenderer, poseStack, position, projection);
            return;
        }
        ChaseCamera.Pose pose = chase.get();
        CameraAccessor camera = (CameraAccessor) mainCamera;
        camera.voidcraft$setDetached(!FighterView.inside());
        camera.voidcraft$setRotation(pose.yaw(), pose.pitch());
        SeatChaseView.applyRoll(mainCamera, pose.roll());
        camera.voidcraft$setPosition(pose.x(), pose.y(), pose.z());
        // The view vanilla builds from the camera's angles, from scratch: the stack is this frame's own, and nothing
        // but the camera's turn (and the mount's) is on it yet.
        PoseStack.Pose last = poseStack.last();
        last.pose().identity();
        last.normal().identity();
        poseStack.mulPose(Axis.ZP.rotationDegrees(pose.roll()));
        poseStack.mulPose(Axis.XP.rotationDegrees(mainCamera.getXRot()));
        poseStack.mulPose(Axis.YP.rotationDegrees(mainCamera.getYRot() + 180.0f));
        Matrix3f inverse = new Matrix3f(poseStack.last().normal());
        inverse.invert();
        RenderSystem.setInverseViewRotationMatrix(inverse);
        original.call(levelRenderer, poseStack, mainCamera.getPosition(), projection);
    }
}
