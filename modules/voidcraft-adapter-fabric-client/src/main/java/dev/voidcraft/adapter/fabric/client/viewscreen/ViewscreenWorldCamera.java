package dev.voidcraft.adapter.fabric.client.viewscreen;

import dev.voidcraft.client.viewscreen.ViewscreenPose;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Mutable vanilla camera adapter for one immutable exterior viewscreen pose. */
final class ViewscreenWorldCamera extends Camera {

    private final Vector3f forward = new Vector3f();
    private final Vector3f up = new Vector3f();
    private final Vector3f left = new Vector3f();
    private final Vector3f baseUp = new Vector3f();
    private final Vector3f rollAxis = new Vector3f();
    private final Quaternionf orientation = new Quaternionf();

    /** Positions this frame's camera without changing the player's real camera state. */
    void setPose(ClientLevel level, Entity viewer, ViewscreenPose pose, float partialTick) {
        setup(level, viewer, false, false, partialTick);
        setPosition(pose.eye().x(), pose.eye().y(), pose.eye().z());
        double horizontal = Math.hypot(pose.forward().x(), pose.forward().z());
        float yaw = (float) Math.toDegrees(Math.atan2(-pose.forward().x(), pose.forward().z()));
        float pitch = (float) Math.toDegrees(Math.atan2(-pose.forward().y(), horizontal));
        setRotation(yaw, pitch);
        forward.set((float) pose.forward().x(), (float) pose.forward().y(), (float) pose.forward().z());
        up.set((float) pose.up().x(), (float) pose.up().y(), (float) pose.up().z());
        left.set(up).cross(forward).normalize();
        orientationFor(forward, up, orientation, baseUp, rollAxis);
        // Camera exposes mutable basis vectors and rotation specifically so its consumers (frustum,
        // fog, and level renderer) agree. Yaw/pitch alone would throw away ship roll.
        rotation().set(orientation);
        getLookVector().set(forward);
        getUpVector().set(up);
        getLeftVector().set(left);
    }

    /**
     * The view rotation a level render needs on its pose stack for a camera with this rotation.
     *
     * <p>{@code LevelRenderer.renderLevel} does not rotate the world itself: it uses the pose stack
     * it is handed as terrain's model-view matrix, and vanilla's {@code GameRenderer} has already
     * multiplied the camera's pitch and yaw onto that stack. A secondary render that passes an
     * identity stack therefore draws every exterior looking due north, whichever way its camera
     * faces — which is how a bow camera on a south-facing hull came to show the ship's own bridge.
     *
     * <p>The camera's rotation carries its local {@code +Z} to the look vector; view space looks down
     * {@code -Z}. So the view rotation is the inverse camera rotation followed by a half turn about
     * {@code Y}, which with no roll is exactly vanilla's {@code XP(pitch) * YP(yaw + 180)}.
     *
     * @param cameraRotation the camera's rotation
     * @param output receives the view rotation
     * @return {@code output}
     */
    static Quaternionf viewRotation(Quaternionf cameraRotation, Quaternionf output) {
        return output.set(cameraRotation).conjugate().premul(HALF_TURN_ABOUT_Y);
    }

    private static final Quaternionf HALF_TURN_ABOUT_Y = new Quaternionf().rotationY((float) Math.PI);

    /**
     * Produces the rotation whose local positive-Z and positive-Y axes are the supplied camera
     * forward and up axes. The final roll is local positive-Z, not a world-space forward vector:
     * JOML post-multiplies {@code rotate*}, so {@code rotateAxis(roll, forward)} would apply a
     * yawed world axis as though it were local and make the quaternion disagree with Camera's
     * basis vectors.
     */
    static Quaternionf orientationFor(Vector3f forward, Vector3f up) {
        return orientationFor(forward, up, new Quaternionf(), new Vector3f(), new Vector3f());
    }

    private static Quaternionf orientationFor(
            Vector3f forward,
            Vector3f up,
            Quaternionf output,
            Vector3f baseUp,
            Vector3f rollAxis) {
        output.rotationTo(0.0f, 0.0f, 1.0f, forward.x, forward.y, forward.z);
        baseUp.set(0.0f, 1.0f, 0.0f).rotate(output);
        baseUp.cross(up, rollAxis);
        float roll = (float) Math.atan2(rollAxis.dot(forward), baseUp.dot(up));
        return output.rotateZ(roll);
    }
}
