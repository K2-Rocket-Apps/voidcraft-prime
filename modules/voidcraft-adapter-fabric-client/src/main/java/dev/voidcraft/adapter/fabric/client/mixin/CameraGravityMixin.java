package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.fighter.FighterView;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorCamera;
import dev.voidcraft.adapter.fabric.client.warp.WarpCamera;
import dev.voidcraft.adapter.fabric.client.warp.WarpHold;
import dev.voidcraft.client.helm.ChaseCamera;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: a held player's camera stands on the deck. Its eye is on the ship's up
 * from their feet, and its angles are their look in the ship's frame; its world orientation is the
 * ship's rotation composed with that look. This is the composition Valkyrien Skies itself uses for
 * a player mounted on a ship, applied to a player standing in a field. F5 composes its rear/front look and
 * collision-shortened boom in this same frame; the held eye remains the first-person targeting origin.
 *
 * <p>Task #34 (ADR-0099): while the Helm's flight view is up, the camera is its chase camera instead, behind and
 * above the ship, and detached, so the pilot's own hand is not drawn across it. ADR-0129 Amendment 2: so is a seated
 * pilot's chase view, whose pose {@code GameRendererSeatChaseMixin} puts back after the ship mount.
 */
@Mixin(Camera.class)
public abstract class CameraGravityMixin {

    @Shadow
    private float xRot;
    @Shadow
    private float yRot;
    @Shadow
    @Final
    private Quaternionf rotation;
    @Shadow
    @Final
    private Vector3f forwards;
    @Shadow
    @Final
    private Vector3f up;
    @Shadow
    @Final
    private Vector3f left;

    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "setup", at = @At("TAIL"))
    private void voidcraft$standOnTheDeck(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
            float partialTick, CallbackInfo callback) {
        // Hull viewscreens also call Camera.setup. They must not resample or replace the main chase frame.
        if ((Object) this != Minecraft.getInstance().gameRenderer.getMainCamera()) {
            return;
        }
        // The Warp camera, watching her go from outside; the tractor movie; the Helm's flight view, or a seated
        // pilot's chase view (ADR-0129 Amendment 2): the same camera behind her.
        Optional<ChaseCamera.Pose> chase = WarpCamera.camera().or(TractorCamera::camera)
                .or(FighterView::camera).or(HelmFlightView::camera).or(SeatChaseView::camera);
        HelmFlightView.resolvedCamera(chase);
        if (chase.isPresent()) {
            WarpHold.elsewhere();
            ChaseCamera.Pose pose = chase.get();
            this.detached = !FighterView.inside();
            setRotation(pose.yaw(), pose.pitch());
            SeatChaseView.applyRoll((Camera) (Object) this, pose.roll());
            setPosition(pose.x(), pose.y(), pose.z());
            return;
        }
        Optional<CrewGravityClient.CameraPose> crew = CrewGravityClient.camera(entity, partialTick, detached, mirrored);
        crew.ifPresent(this::voidcraft$place);
        // While a warp jump has moved them and not yet her, or her and not yet them, the view stays in her room.
        WarpHold.frame(entity, ((Camera) (Object) this).getPosition(), yRot, xRot, new Quaterniond(rotation),
                crew.map(CrewGravityClient.CameraPose::shipRotation)).ifPresent(this::voidcraft$place);
    }

    @Unique
    private void voidcraft$place(CrewGravityClient.CameraPose pose) {
        setPosition(pose.eye().x(), pose.eye().y(), pose.eye().z());
        xRot = pose.localPitch();
        yRot = pose.localYaw();
        Quaterniond world = pose.rotation();
        rotation.set((float) world.x(), (float) world.y(), (float) world.z(), (float) world.w());
        forwards.set(0.0f, 0.0f, 1.0f);
        rotation.transform(forwards);
        up.set(0.0f, 1.0f, 0.0f);
        rotation.transform(up);
        left.set(1.0f, 0.0f, 0.0f);
        rotation.transform(left);
    }
}
