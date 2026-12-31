package dev.voidcraft.adapter.fabric.client.seat;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.camera.CameraCollisionGeometry;
import dev.voidcraft.adapter.fabric.client.camera.ChaseCameraCollision;
import dev.voidcraft.adapter.fabric.client.seat.holo.SeatCameraFeed;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.seat.CommandSeatBlock;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.client.helm.ChaseCameraBoom;
import dev.voidcraft.client.helm.FighterChaseCamera;
import dev.voidcraft.client.helm.SeatCameraState;
import dev.voidcraft.client.helm.SeatExteriorCamera;
import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * A seated pilot's chase view (ADR-0129 Amendment 2, plan §6.3): the Helm flight view's key (V by default) puts the
 * camera behind and above the ship, as the Helm's flight view does, and a second press brings it back to the seat.
 *
 * <p>It is the camera and nothing else. The pilot stays seated, flies with the same keys and mouse, and every command
 * still goes through the seat channel. The seat's screen HUD gives way to the rig standing round the chair, as in
 * third person, and the conformal marks are drawn from this camera's own pose. Standing up turns it off, so the next
 * sit starts in the seat.
 *
 * <p>Valkyrien Skies mounts the camera of a player riding anything in a shipyard after the camera's own setup, so the
 * pose is put back after that (the {@code GameRendererSeatChaseMixin}).
 */
public final class SeatChaseView {

    private static final SeatCameraState SELECTION = new SeatCameraState();
    private static boolean fighter;
    private static CameraType previousCameraType;
    private static final FighterChaseCamera FIGHTER_CAMERA = new FighterChaseCamera();
    private static final ChaseCameraBoom BOOM = new ChaseCameraBoom();

    private SeatChaseView() {
    }

    /** Turns the view on or off; the seat's input reads the key. */
    static void toggle() {
        SELECTION.toggleChase();
        BOOM.reset();
    }

    /** Selects an exterior forward eye without moving the seated rider. */
    static void toggleFpv() {
        SELECTION.toggleFpv();
        FIGHTER_CAMERA.recenter();
        BOOM.reset();
    }

    /** @return whether this frame resolved the exterior forward camera, with the chair HUD retained */
    public static boolean exteriorFpvResolved() {
        return SELECTION.resolved() == SeatCameraState.Mode.EXTERIOR_FPV && SeatClientState.seated();
    }

    /** Back to the seat's own camera: on standing up, and at each connection boundary. */
    public static void reset() {
        fighter(false);
        SELECTION.reset();
        FIGHTER_CAMERA.reset();
        BOOM.reset();
        SeatCameraFeed.reset();
    }

    /** Selects the seated input profile; changing it clears the previous profile's camera state. */
    public static void fighter(boolean value) {
        Minecraft client = Minecraft.getInstance();
        if (fighter != value) {
            if (value) {
                previousCameraType = client.options.getCameraType();
            } else if (previousCameraType != null) {
                client.options.setCameraType(previousCameraType);
                previousCameraType = null;
            }
            FIGHTER_CAMERA.reset();
            BOOM.reset();
            fighter = value;
        }
        if (value) {
            // V owns the fighter's two views, even when the player arrived in vanilla third person or used F5.
            client.options.setCameraType(CameraType.FIRST_PERSON);
        }
    }

    /** Adds client-only free-look angles; first-person remains the existing seated camera. */
    public static void orbit(double yawDeltaDegrees, double pitchDeltaDegrees) {
        FIGHTER_CAMERA.orbit(yawDeltaDegrees, pitchDeltaDegrees);
    }

    /** Faces the bow after free-look is released. */
    public static void recenter() {
        FIGHTER_CAMERA.recenter();
    }

    /** Changes the fighter chase distance by a bounded multiplier. */
    public static void zoom(double factor) {
        FIGHTER_CAMERA.zoom(factor);
    }

    /** Completes vanilla yaw/pitch with camera-local roll and keeps all camera basis vectors consistent. */
    public static void applyRoll(Camera camera, float degrees) {
        if (degrees == 0) {
            return;
        }
        camera.rotation().rotateZ((float) Math.toRadians(degrees));
        camera.getLookVector().set(0, 0, 1).rotate(camera.rotation());
        camera.getUpVector().set(0, 1, 0).rotate(camera.rotation());
        camera.getLeftVector().set(1, 0, 0).rotate(camera.rotation());
    }

    /**
     * Whether the pilot asked for the chase view and is seated. The camera is the chase camera only when
     * {@link #camera} has a pose as well; what the screen draws follows {@code HelmFlightView.chasing}, this frame's
     * camera, not this.
     *
     * @return whether it is asked for
     */
    public static boolean on() {
        return SELECTION.requested() != SeatCameraState.Mode.CHAIR && SeatClientState.seated();
    }

    /**
     * The chase camera's pose this frame, when the view is on.
     *
     * @return the pose, empty when the view is off or the ship is not rendered
     */
    public static Optional<ChaseCamera.Pose> camera() {
        if (!on()) {
            SELECTION.resolve(false);
            return Optional.empty();
        }
        Minecraft client = Minecraft.getInstance();
        Optional<ChaseCamera.Pose> pose = SELECTION.requested() == SeatCameraState.Mode.EXTERIOR_FPV
                ? forwardCamera(client) : fighter ? fighterCamera(client) : HelmFlightView.chaseOfShipCarrying(client);
        SELECTION.resolve(pose.isPresent());
        return pose;
    }

    private static Optional<ChaseCamera.Pose> forwardCamera(Minecraft client) {
        var seated = SeatClientState.placedChair().filter(block -> block.current(client.level));
        if (client.player == null || seated.isEmpty()) {
            return Optional.empty();
        }
        var block = seated.orElseThrow();
        var chair = block.pos();
        var state = block.level().getBlockState(chair);
        if (!(state.getBlock() instanceof CommandSeatBlock)) {
            return Optional.empty();
        }
        Optional<Long> ship = block.owner();
        Optional<Matrix4dc> transform = ship.flatMap(id -> ClientShips.engine().renderShipToWorld(client.level, id));
        Optional<BlockRegion> extent = ship.flatMap(id -> ClientShips.engine().blockExtent(client.level, id));
        if (transform.isEmpty() || extent.isEmpty()) {
            return Optional.empty();
        }
        Direction facing = state.getValue(CommandSeatBlock.FACING);
        SeatFrame frame = new SeatFrame(chair.getX(), chair.getY(), chair.getZ(), facing.getStepX(), facing.getStepZ());
        double radius = CameraCollisionGeometry.nearPlaneRadius(RenderSystem.getProjectionMatrix());
        ViewscreenPose optics = SeatExteriorCamera.forward(transform.get(), extent.get(), frame, radius + 0.1);
        Vec3 eye = new Vec3(optics.eye().x(), optics.eye().y(), optics.eye().z());
        Vector3d origin = transform.get().transformPosition(new Vector3d(chair.getX() + 0.5,
                chair.getY() + 1.29, chair.getZ() + 0.5));
        double limit = client.options.getEffectiveRenderDistance() * 16.0 * 0.75;
        double clear = ChaseCameraCollision.clearFraction(client.level, eye, eye, radius);
        if (!Double.isFinite(clear) || clear < 1 || eye.distanceToSqr(new Vec3(origin.x, origin.y, origin.z))
                > limit * limit) {
            return Optional.empty();
        }
        return Optional.of(SeatExteriorCamera.mainPose(SeatExteriorCamera.look(optics,
                FIGHTER_CAMERA.orbitYaw(), FIGHTER_CAMERA.orbitPitch())));
    }

    private static Optional<ChaseCamera.Pose> fighterCamera(Minecraft client) {
        if (client.player == null || client.level == null) {
            return Optional.empty();
        }
        Optional<Long> ship = ClientShips.engine().shipCarrying(client.player);
        if (ship.isEmpty()) {
            return Optional.empty();
        }
        Optional<Matrix4dc> transform = ClientShips.engine().renderShipToWorld(client.level, ship.get());
        Optional<BlockRegion> extent = ClientShips.engine().blockExtent(client.level, ship.get());
        if (transform.isEmpty() || extent.isEmpty()) {
            return Optional.empty();
        }
        BlockRegion blocks = extent.get();
        Matrix4dc render = transform.get();
        Vector3d centre = render.transformPosition(new Vector3d(
                (blocks.min().x() + blocks.max().x() + 1) / 2.0,
                (blocks.min().y() + blocks.max().y() + 1) / 2.0,
                (blocks.min().z() + blocks.max().z() + 1) / 2.0));
        Vector3d forward = render.transformDirection(new Vector3d(0, 0, 1)).normalize();
        Vector3d up = render.transformDirection(new Vector3d(0, 1, 0)).normalize();
        double length = blocks.max().z() - blocks.min().z() + 1;
        double maxEyeOffset = client.options.getEffectiveRenderDistance() * 16.0 * 0.75;
        ChaseCamera.Pose ideal = FIGHTER_CAMERA.behind(centre.x, centre.y, centre.z,
                forward.x, forward.y, forward.z, up.x, up.y, up.z, length, maxEyeOffset);
        // Reuse #518's bounded collision boundary for the fighter's full-attitude orbit too.
        Vec3 pivot = new Vec3(centre.x, centre.y, centre.z);
        Vec3 eye = new Vec3(ideal.x(), ideal.y(), ideal.z());
        double radius = CameraCollisionGeometry.nearPlaneRadius(RenderSystem.getProjectionMatrix());
        AABB bounds = new AABB(blocks.min().x(), blocks.min().y(), blocks.min().z(),
                (double) blocks.max().x() + 1, (double) blocks.max().y() + 1, (double) blocks.max().z() + 1);
        double outside = CameraCollisionGeometry.exteriorFraction(pivot, eye, radius, render, bounds);
        if (!Double.isFinite(outside) || outside >= 1) {
            return Optional.empty(); // The hull cannot fit within this render-distance/zoom envelope.
        }
        Vec3 anchor = pivot.lerp(eye, outside);
        double clear = ChaseCameraCollision.clearFraction(client.level, anchor, eye, radius);
        if (!Double.isFinite(clear) || clear <= 0) {
            return Optional.empty();
        }
        double span = anchor.distanceTo(eye);
        double safe = clear == 1 ? span : Math.max(0, span * clear - 0.01);
        double extension = BOOM.update(safe, System.nanoTime() / 1e9);
        double safeRadius = pivot.distanceTo(anchor) + extension;
        return Optional.of(FIGHTER_CAMERA.behind(centre.x, centre.y, centre.z,
                forward.x, forward.y, forward.z, up.x, up.y, up.z, length, safeRadius));
    }
}
