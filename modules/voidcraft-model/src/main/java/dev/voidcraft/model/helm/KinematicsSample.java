package dev.voidcraft.model.helm;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One high-rate kinematics sample for interpolation. Presentation only.
 *
 * <p>Replicated on ADR-0003's {@code high-rate-presentation} class (unreliable, timestamped,
 * DROP_OLDEST, spatial). DROP_OLDEST is not COALESCE: a full queue discards the oldest sample
 * rather than merging payloads. A client may interpolate between two samples; it must not write
 * the result back into authoritative kinematics, and it must not invent actuator availability.
 *
 * @param ship the ship
 * @param tick the server tick the sample was committed
 * @param sequence a per-ship kinematics sequence, strictly increasing
 * @param position world position of the frame's world anchor
 * @param orientation the ship's orientation
 * @param linearVelocityMetresPerSecond world linear velocity
 * @param angularVelocityRadiansPerSecond world angular velocity
 */
public record KinematicsSample(
        ShipKey ship,
        TickStamp tick,
        long sequence,
        WorldPoint position,
        Rotation orientation,
        WorldVector linearVelocityMetresPerSecond,
        WorldVector angularVelocityRadiansPerSecond) {

    public KinematicsSample {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(orientation, "orientation");
        Objects.requireNonNull(linearVelocityMetresPerSecond, "linearVelocityMetresPerSecond");
        Objects.requireNonNull(angularVelocityRadiansPerSecond, "angularVelocityRadiansPerSecond");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("kinematics sequence must be positive, got " + sequence);
        }
    }
}
