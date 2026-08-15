package dev.voidcraft.contract.helm;

import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One high-rate kinematics projection for one observer.
 *
 * <p>Spatial entitlement: any observer who can see the ship receives the same pose. Interpolation
 * is a client presentation step; this record is the server sample. Empty when the observer is
 * not entitled or no sample has been accepted.
 *
 * @param tick the server tick
 * @param sequence per-ship kinematics sequence
 * @param position world position
 * @param orientation orientation
 * @param linearVelocityMetresPerSecond world linear velocity
 * @param angularVelocityRadiansPerSecond world angular velocity
 */
public record KinematicsProjection(
        TickStamp tick,
        long sequence,
        WorldPoint position,
        Rotation orientation,
        WorldVector linearVelocityMetresPerSecond,
        WorldVector angularVelocityRadiansPerSecond) {

    public KinematicsProjection {
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(orientation, "orientation");
        Objects.requireNonNull(linearVelocityMetresPerSecond, "linearVelocityMetresPerSecond");
        Objects.requireNonNull(angularVelocityRadiansPerSecond, "angularVelocityRadiansPerSecond");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("kinematics sequence must be positive, got " + sequence);
        }
    }

    /**
     * Wrap a sample as an optional projection.
     *
     * @param projection the projection
     * @return the optional
     */
    public static Optional<KinematicsProjection> ofNullable(KinematicsProjection projection) {
        return Optional.ofNullable(projection);
    }
}
