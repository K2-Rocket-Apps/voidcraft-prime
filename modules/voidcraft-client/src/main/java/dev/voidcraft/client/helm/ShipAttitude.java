package dev.voidcraft.client.helm;

import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * A ship's orientation relative to the world, read off its own render transform.
 *
 * <p>Issue #166's performance constraint is that attitude costs no new per-tick server work: the
 * transform this is built from is already what Valkyrien Skies renders the hull's blocks with
 * (already interpolated, already authoritative), so this type only ever decomposes a transform the
 * client already had for another reason. It never touches the network or invents its own physics.
 *
 * <p>Heading and pitch come directly from the ship's forward axis; roll is measured as how far the
 * ship's actual up vector is banked away from the "wings level" up a pilot would expect at that
 * heading and pitch — the same construction a flight-sim attitude indicator uses, and the reason
 * this needs both the forward and the up axis rather than a single Euler decomposition, which would
 * disagree with itself near vertical pitch depending on which rotation order it assumed.
 *
 * @param headingDegrees compass-style heading of the bow, {@code [0, 360)}, {@code 0} on ship-local
 *     {@code +Z} (ADR-0015's forward), increasing clockwise seen from above as a compass and
 *     Minecraft's own yaw do: a turn to starboard raises it (ADR-0062)
 * @param pitchDegrees nose up positive, {@code [-90, 90]}
 * @param rollDegrees bank angle, positive to starboard, {@code (-180, 180]}
 */
public record ShipAttitude(double headingDegrees, double pitchDegrees, double rollDegrees) {

    private static final Vector3d WORLD_UP = new Vector3d(0, 1, 0);

    /**
     * Below this squared length, the ship's forward axis is close enough to vertical that a
     * "wings level" reference cannot be constructed; roll reads as level rather than undefined.
     */
    private static final double GIMBAL_EPSILON = 1e-9;

    public ShipAttitude {
        if (!Double.isFinite(headingDegrees) || headingDegrees < 0.0 || headingDegrees >= 360.0) {
            throw new IllegalArgumentException("heading must be in [0, 360), got " + headingDegrees);
        }
        if (!Double.isFinite(pitchDegrees) || pitchDegrees < -90.0 || pitchDegrees > 90.0) {
            throw new IllegalArgumentException("pitch must be in [-90, 90], got " + pitchDegrees);
        }
        if (!Double.isFinite(rollDegrees) || rollDegrees <= -180.0 || rollDegrees > 180.0) {
            throw new IllegalArgumentException("roll must be in (-180, 180], got " + rollDegrees);
        }
    }

    /**
     * Decomposes a ship-to-world transform into heading, pitch and roll.
     *
     * @param shipToWorld the ship's render transform, rotation and translation only (no shear or
     *     non-uniform scale, which nothing in this codebase applies to a ship)
     * @return the attitude
     */
    public static ShipAttitude fromShipToWorld(Matrix4dc shipToWorld) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Vector3d forward = shipToWorld.transformDirection(new Vector3d(0, 0, 1)).normalize();
        Vector3d up = shipToWorld.transformDirection(new Vector3d(0, 1, 0)).normalize();

        // Clockwise from above: starboard is -X, so a bow swung toward -X has turned right.
        double heading = Math.toDegrees(Math.atan2(-forward.x, forward.z));
        if (heading < 0.0) {
            heading += 360.0;
        }
        // Floating-point atan2 can land exactly on -0 and then on 360 after the wrap; the record is [0, 360).
        if (heading >= 360.0) {
            heading = 0.0;
        }
        double pitch = Math.toDegrees(Math.asin(clamp(forward.y, -1.0, 1.0)));

        Vector3d referenceRight = new Vector3d(forward).cross(WORLD_UP);
        if (referenceRight.lengthSquared() < GIMBAL_EPSILON) {
            return new ShipAttitude(heading, pitch, 0.0);
        }
        referenceRight.normalize();
        Vector3d referenceUp = new Vector3d(referenceRight).cross(forward).normalize();
        double roll = Math.toDegrees(Math.atan2(up.dot(referenceRight), up.dot(referenceUp)));
        if (roll <= -180.0) {
            roll += 360.0;
        }
        return new ShipAttitude(heading, pitch, roll);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
