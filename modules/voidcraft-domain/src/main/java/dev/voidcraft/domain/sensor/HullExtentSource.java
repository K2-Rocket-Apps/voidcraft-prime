package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * How large a hull is, for the two things a sweep needs a size for: the size band it discloses, and
 * the bounding radius it tests occlusion against.
 *
 * <p>Voidcraft has no per-ship hull extent of its own yet. What it does have is
 * {@code ShieldFieldGeometry}, whose half-extents are the modelled volume Issue #20 already fits to
 * a hull — so {@link #ofShields} is a real measurement rather than an assumption, for any ship that
 * has a shield bank.
 *
 * <p>{@code nominalMetres} is what a ship without one gets, and it is a stated fallback rather than
 * a hidden constant: a hull whose size nothing measures is disclosed at the configured nominal
 * size, and the size band an observer sees for it is therefore a property of the server's
 * configuration and not of the ship. That is worth knowing, which is why it is a named parameter of
 * this factory instead of a literal somewhere in the sweep.
 */
@FunctionalInterface
public interface HullExtentSource {

    /**
     * A ship's largest dimension.
     *
     * @param ship the ship
     * @return the size in metres, empty when nothing can measure it
     */
    OptionalDouble sizeMetres(ShipKey ship);

    /**
     * Measures a hull from its shield field, falling back to a configured nominal size.
     *
     * @param shields read-only access to shield banks
     * @param nominalMetres the size a ship with no shield bank is treated as, positive
     * @return the source
     */
    static HullExtentSource ofShields(ShieldSnapshotSource shields, double nominalMetres) {
        Objects.requireNonNull(shields, "shields");
        if (!Double.isFinite(nominalMetres) || nominalMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "nominal hull size must be finite and positive, got " + nominalMetres);
        }
        return ship -> shields.snapshotOf(ship)
                .map(snapshot -> {
                    double halfX = Math.abs(snapshot.geometry().halfExtents().x());
                    double halfY = Math.abs(snapshot.geometry().halfExtents().y());
                    double halfZ = Math.abs(snapshot.geometry().halfExtents().z());
                    double largest = 2.0 * Math.max(halfX, Math.max(halfY, halfZ));
                    return OptionalDouble.of(largest > 0.0 ? largest : nominalMetres);
                })
                .orElseGet(() -> OptionalDouble.of(nominalMetres));
    }
}
