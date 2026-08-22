package dev.voidcraft.domain.sensor;

/**
 * The observer-relative facts a reduction needs that a target's own truth cannot supply.
 *
 * <p>Bearing and range are not properties of a ship; they are properties of a pair. Keeping them
 * out of {@link ShipTruth} is what stops the truth object becoming a per-observer object, which is
 * the shape that historically ends with a server accidentally shipping one observer's view to
 * another.
 *
 * @param rangeMetres distance from the observer, non-negative
 * @param bearingDegrees direction from the observer, 0 to 360 exclusive
 * @param underWay whether the target is moving appreciably
 */
public record ObservationGeometry(double rangeMetres, double bearingDegrees, boolean underWay) {

    public ObservationGeometry {
        if (!Double.isFinite(rangeMetres) || rangeMetres < 0.0) {
            throw new IllegalArgumentException("range must be finite and non-negative");
        }
        if (!Double.isFinite(bearingDegrees) || bearingDegrees < 0.0 || bearingDegrees >= 360.0) {
            throw new IllegalArgumentException(
                    "bearing must be 0..360 exclusive, got " + bearingDegrees);
        }
    }
}
