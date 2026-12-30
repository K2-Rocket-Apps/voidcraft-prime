package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * The observer-relative facts a reduction needs that a target's own truth cannot supply.
 *
 * <p>Bearing and range are not properties of a ship; they are properties of a pair. Keeping them
 * out of {@link ShipTruth} is what stops the truth object becoming a per-observer object, which is
 * the shape that historically ends with a server accidentally shipping one observer's view to
 * another.
 *
 * <p>The believed relation is the same kind of fact, and Issue #224 put it here for the same
 * reason: whether a contact is hostile is a question about <em>this</em> observer's ship and that
 * contact — two observers looking at one hull can rightly disagree — so it cannot be a scalar on
 * the target's truth. It is supplied by a {@link RelationSource} and disclosed by
 * {@link TruthReduction} at exactly the tiers the matrix already grants {@code IFF_RELATION}.
 *
 * @param rangeMetres distance from the observer, non-negative
 * @param bearingDegrees direction from the observer, 0 to 360 exclusive
 * @param underWay whether the target is moving appreciably
 * @param relation what the observer's ship believes the target to be, empty when nothing assessed it
 * @param aspect which shield region faces the observing ship, if resolved by its own survey
 */
public record ObservationGeometry(
        double rangeMetres, double bearingDegrees, boolean underWay, Optional<IffRelation> relation,
        Optional<ShieldRegion> aspect) {

    public ObservationGeometry {
        if (!Double.isFinite(rangeMetres) || rangeMetres < 0.0) {
            throw new IllegalArgumentException("range must be finite and non-negative");
        }
        if (!Double.isFinite(bearingDegrees) || bearingDegrees < 0.0 || bearingDegrees >= 360.0) {
            throw new IllegalArgumentException(
                    "bearing must be 0..360 exclusive, got " + bearingDegrees);
        }
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(aspect, "aspect");
    }

    /** A return without a fitted shield aspect. */
    public ObservationGeometry(double rangeMetres, double bearingDegrees, boolean underWay,
            Optional<IffRelation> relation) {
        this(rangeMetres, bearingDegrees, underWay, relation, Optional.empty());
    }

    /**
     * Geometry with no assessed relation.
     *
     * @param rangeMetres distance from the observer, non-negative
     * @param bearingDegrees direction from the observer, 0 to 360 exclusive
     * @param underWay whether the target is moving appreciably
     */
    public ObservationGeometry(double rangeMetres, double bearingDegrees, boolean underWay) {
        this(rangeMetres, bearingDegrees, underWay, Optional.empty());
    }
}
