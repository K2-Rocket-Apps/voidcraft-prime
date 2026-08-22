package dev.voidcraft.model.sensor;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What an observer believes about where a contact is and where it is going.
 *
 * <p>This is a belief, not a reading of the target. The server holds the target's actual transform
 * elsewhere and never copies it here: an estimate is produced from an observation and then ages,
 * so a contact five seconds old carries a five-second-old position with a sigma that says so.
 *
 * <p>The sigmas are not decoration. ADR-0002's invariant is that absence of knowledge is never
 * zero or default truth, and a position with no stated uncertainty is exactly that failure: the
 * client would draw a point where the server only knows a region.
 *
 * @param position the believed world position
 * @param velocity the believed world velocity, metres per second
 * @param positionSigmaMetres one standard deviation of the position estimate, non-negative
 * @param velocitySigmaMetresPerSecond one standard deviation of the velocity estimate, non-negative
 * @param sizeMetres the believed largest hull dimension, positive
 */
public record ContactEstimate(
        WorldPoint position,
        WorldVector velocity,
        double positionSigmaMetres,
        double velocitySigmaMetresPerSecond,
        double sizeMetres) {

    public ContactEstimate {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        requireFiniteNonNegative(positionSigmaMetres, "positionSigmaMetres");
        requireFiniteNonNegative(velocitySigmaMetresPerSecond, "velocitySigmaMetresPerSecond");
        if (!Double.isFinite(sizeMetres) || sizeMetres <= 0.0) {
            throw new IllegalArgumentException("size must be finite and positive, got " + sizeMetres);
        }
    }

    private static void requireFiniteNonNegative(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be finite and non-negative, got " + value);
        }
    }
}
