package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * Interpolates two kinematics samples for client presentation.
 *
 * <p>Position and velocity lerp. Orientation nlerps on the short arc and renormalises through
 * {@link Rotation#normalized} — presentation math, not a Ship API composition operator. ADR-0014
 * kept {@code Rotation} free of compose because no gameplay consumer needed it; interpolation is
 * not that consumer, and the result is never written back into authoritative kinematics.
 */
public final class KinematicsInterpolator {

    private KinematicsInterpolator() {
    }

    /**
     * Interpolate between two samples at {@code alpha} in {@code [0, 1]}. {@code 0} is
     * {@code from}; {@code 1} is {@code to}.
     *
     * @param from the earlier sample
     * @param to the later sample
     * @param alpha blend factor, clamped to {@code [0, 1]}
     * @return the presented pose
     */
    public static PresentedPose interpolate(KinematicsSample from, KinematicsSample to, double alpha) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!from.ship().equals(to.ship())) {
            throw new IllegalArgumentException(
                    "cannot interpolate kinematics of " + from.ship() + " with " + to.ship());
        }
        double t = clamp01(alpha);
        WorldPoint position = lerp(from.position(), to.position(), t);
        Rotation orientation = nlerp(from.orientation(), to.orientation(), t);
        WorldVector linear = lerp(from.linearVelocityMetresPerSecond(), to.linearVelocityMetresPerSecond(), t);
        WorldVector angular = lerp(
                from.angularVelocityRadiansPerSecond(), to.angularVelocityRadiansPerSecond(), t);
        return new PresentedPose(from.ship(), position, orientation, linear, angular, false);
    }

    /**
     * Hold a single sample with no blend. Used for late join before a second sample arrives.
     *
     * @param sample the only sample
     * @return the presented pose
     */
    public static PresentedPose hold(KinematicsSample sample) {
        Objects.requireNonNull(sample, "sample");
        return new PresentedPose(
                sample.ship(),
                sample.position(),
                sample.orientation(),
                sample.linearVelocityMetresPerSecond(),
                sample.angularVelocityRadiansPerSecond(),
                false);
    }

    static double clamp01(double value) {
        if (!Double.isFinite(value) || value <= 0.0) {
            return 0.0;
        }
        return Math.min(value, 1.0);
    }

    private static WorldPoint lerp(WorldPoint from, WorldPoint to, double t) {
        return from.plus(to.minus(from).scaled(t));
    }

    private static WorldVector lerp(WorldVector from, WorldVector to, double t) {
        return from.plus(to.plus(from.scaled(-1.0)).scaled(t));
    }

    private static Rotation nlerp(Rotation from, Rotation to, double t) {
        double dot = from.x() * to.x() + from.y() * to.y() + from.z() * to.z() + from.w() * to.w();
        double sign = dot < 0.0 ? -1.0 : 1.0;
        return Rotation.normalized(
                from.x() + t * (sign * to.x() - from.x()),
                from.y() + t * (sign * to.y() - from.y()),
                from.z() + t * (sign * to.z() - from.z()),
                from.w() + t * (sign * to.w() - from.w()));
    }
}
