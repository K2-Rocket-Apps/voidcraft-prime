package dev.voidcraft.client.gravity;

import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The geometry of standing in a ship's artificial gravity (ADR-0079): a player whose feet, velocity
 * and look live in the ship's own frame, carried out to the world by the ship's transform.
 *
 * <p>Pure and engine-neutral. The transform is a JOML ship-to-world matrix, the same value
 * {@code ViewscreenPose} and {@code ShipAttitude} already take, so nothing here names a Valkyrien
 * Skies or Minecraft type. Angles follow Minecraft's convention: yaw 0 looks toward +Z, yaw 90
 * toward −X, pitch 90 straight down.
 */
public final class ShipSpaceMotion {

    private ShipSpaceMotion() {
    }

    /**
     * A look direction as Minecraft angles.
     *
     * @param yawDegrees yaw, degrees
     * @param pitchDegrees pitch, degrees, positive down
     */
    public record YawPitch(double yawDegrees, double pitchDegrees) {
    }

    /**
     * The unit look vector for a yaw and pitch.
     *
     * @param yawDegrees yaw
     * @param pitchDegrees pitch, positive down
     * @return the look vector
     */
    public static Vector3d look(double yawDegrees, double pitchDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        double cosPitch = Math.cos(pitch);
        return new Vector3d(-Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch);
    }

    /**
     * The yaw and pitch of a direction; the roll a direction cannot carry is dropped.
     *
     * @param direction a non-zero direction
     * @return its angles
     */
    public static YawPitch yawPitchOf(Vector3dc direction) {
        Vector3d unit = new Vector3d(direction).normalize();
        double pitch = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, -unit.y()))));
        double yaw = Math.toDegrees(Math.atan2(-unit.x(), unit.z()));
        return new YawPitch(yaw, pitch);
    }

    /**
     * Where a ship-local look points in the world.
     *
     * @param shipToWorld the ship's transform
     * @param local the look in the ship's frame
     * @return the same look in world angles
     */
    public static YawPitch toWorld(Matrix4dc shipToWorld, YawPitch local) {
        Vector3d direction = shipToWorld.transformDirection(look(local.yawDegrees(), local.pitchDegrees()),
                new Vector3d());
        return yawPitchOf(direction);
    }

    /**
     * A world look as the ship's crew would describe it.
     *
     * @param shipToWorld the ship's transform
     * @param world the look in world angles
     * @return the same look in the ship's frame
     */
    public static YawPitch toLocal(Matrix4dc shipToWorld, YawPitch world) {
        Matrix4d worldToShip = new Matrix4d(shipToWorld).invert();
        return yawPitchOf(worldToShip.transformDirection(look(world.yawDegrees(), world.pitchDegrees()),
                new Vector3d()));
    }

    /**
     * @param shipToWorld the ship's transform
     * @param local a ship-local point
     * @return that point in the world
     */
    public static Vector3d toWorldPoint(Matrix4dc shipToWorld, Vector3dc local) {
        return shipToWorld.transformPosition(new Vector3d(local));
    }

    /**
     * @param shipToWorld the ship's transform
     * @param world a world point
     * @return that point in the ship's frame
     */
    public static Vector3d toLocalPoint(Matrix4dc shipToWorld, Vector3dc world) {
        return new Matrix4d(shipToWorld).invert().transformPosition(new Vector3d(world));
    }

    /**
     * The ship's up, in the world.
     *
     * @param shipToWorld the ship's transform
     * @return a unit vector
     */
    public static Vector3d up(Matrix4dc shipToWorld) {
        return shipToWorld.transformDirection(new Vector3d(0, 1, 0)).normalize();
    }

    /**
     * Where the eye of someone standing on the deck is: {@code eyeHeight} along the ship's up from
     * their feet, which is the whole point of the field.
     *
     * @param shipToWorld the ship's transform
     * @param localFeet their feet, ship-local
     * @param eyeHeight their eye height, in blocks
     * @return the eye, in the world
     */
    public static Vector3d eye(Matrix4dc shipToWorld, Vector3dc localFeet, double eyeHeight) {
        return toWorldPoint(shipToWorld, new Vector3d(localFeet).add(0, eyeHeight, 0));
    }

    /** What a tick keeps of a grounded walker's horizontal speed, times the block's own friction. */
    public static final double GROUND_DAMPING = 0.91;

    /**
     * How hard a grounded walker pushes in one tick ({@code LivingEntity.getFrictionInfluencedSpeed}):
     * the movement-speed attribute scaled by the block's own friction cubed. The {@link #GROUND_DAMPING}
     * belongs to the damping only; putting it in the cube too made held players walk a third faster
     * than anyone else.
     *
     * @param movementSpeed the player's movement-speed attribute (0.1 walking, 0.13 sprinting)
     * @param slipperiness the friction of the block under them (0.6 for most)
     * @return the impulse's size
     */
    public static double groundImpulse(double movementSpeed, double slipperiness) {
        return movementSpeed * (0.21600002 / (slipperiness * slipperiness * slipperiness));
    }

    /**
     * Minecraft's own walk impulse ({@code Entity.getInputVector}), in whichever frame the yaw is.
     *
     * @param strafe the strafe input, left positive
     * @param forward the forward input
     * @param speed the speed the input is scaled to
     * @param yawDegrees the yaw it is turned by
     * @return the impulse; zero for no input
     */
    public static Vector3d inputVector(double strafe, double forward, double speed, double yawDegrees) {
        Vector3d input = new Vector3d(strafe, 0, forward);
        double lengthSquared = input.lengthSquared();
        if (lengthSquared < 1.0e-7) {
            return new Vector3d();
        }
        if (lengthSquared > 1.0) {
            input.normalize();
        }
        input.mul(speed);
        double yaw = Math.toRadians(yawDegrees);
        double sin = Math.sin(yaw);
        double cos = Math.cos(yaw);
        return new Vector3d(input.x() * cos - input.z() * sin, input.y(), input.z() * cos + input.x() * sin);
    }

    /**
     * The camera orientation of someone standing on the deck: the ship's rotation, then their own
     * look within it. The same composition Valkyrien Skies uses for a player mounted on a ship.
     *
     * @param shipToWorld the ship's transform
     * @param local their look in the ship's frame
     * @return the world orientation of the camera
     */
    public static Quaterniond cameraRotation(Matrix4dc shipToWorld, YawPitch local) {
        return cameraRotation(shipToWorld.getNormalizedRotation(new Quaterniond()), local);
    }

    /** Composes an already sampled ship quaternion with the local look, without resampling a moving frame. */
    public static Quaterniond cameraRotation(Quaterniondc shipRotation, YawPitch local) {
        Quaterniond look = new Quaterniond()
                .rotateY(Math.toRadians(-local.yawDegrees()))
                .rotateX(Math.toRadians(local.pitchDegrees()))
                .normalize();
        return new Quaterniond(shipRotation).mul(look);
    }

    /** Vanilla front F5 reverses the look in the deck frame, before composing the ship's rotation. */
    public static YawPitch viewLook(YawPitch local, boolean mirrored) {
        return mirrored ? new YawPitch(local.yawDegrees() + 180.0, -local.pitchDegrees()) : local;
    }

    /** Places a boom behind the rendered eye using the camera's composed world orientation. */
    public static Vector3d cameraOffset(Vector3dc eye, Quaterniondc rotation, double distance) {
        return new Vector3d(eye).sub(rotation.transform(new Vector3d(0, 0, distance)));
    }

    /**
     * A point from the player model (metres, +Y down) through the same scale, origin and yaw as its mesh.
     * Used by held equipment's visual muzzle; this never changes an authoritative firing ray.
     */
    public static Vector3d playerModelPoint(Vector3dc feet, Quaterniondc ship, double localYaw,
            Vector3dc model, double crouchOffset) {
        return new Matrix4d().translation(feet).rotate(ship).translate(0, crouchOffset, 0)
                .rotateY(Math.toRadians(180.0 - localYaw)).scale(-0.9375, -0.9375, 0.9375)
                .translate(0, -1.501, 0).transformPosition(new Vector3d(model));
    }

    /**
     * A yaw moved by whole turns to sit within half a turn of another, so an angle interpolated from
     * the one to the other goes the short way round.
     *
     * @param near the angle to stay near
     * @param yawDegrees the angle to move
     * @return an equivalent angle within 180 degrees of {@code near}
     */
    public static double unwrapNear(double near, double yawDegrees) {
        double delta = yawDegrees - near;
        delta -= 360.0 * Math.floor((delta + 180.0) / 360.0);
        return near + delta;
    }
}
