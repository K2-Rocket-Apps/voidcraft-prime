package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;

/**
 * The world as a sweep needs to see it: where the observer is pointing, and what is out there.
 *
 * <p>Two methods, and the split is the whole design. The frame is how an array's ship-local facing
 * becomes a world boresight, which is the only coordinate conversion the sweep performs and is
 * therefore named rather than scattered. The candidate query is bounded by both a radius and a
 * count, because "everything in the world" is the unbounded per-tick read the architecture rules
 * forbid, and a sweep that asked for it would scale with the server rather than with the ship.
 *
 * <p>Implementations belong to the adapter boundary: resolving a ship's frame is a Valkyrien Skies
 * question and no type here names one.
 */
public interface SensorWorldView {

    /**
     * The observer's current frame, for converting ship-local array placement into world space.
     *
     * @param ship the observing ship
     * @return its frame, empty when the ship is not currently addressable
     */
    Optional<ShipFrame> frameOf(ShipKey ship);

    /**
     * Ships that could plausibly be observed from a point, other than the observer itself.
     *
     * @param observer the observing ship, which is never returned
     * @param origin where to search from
     * @param radiusMetres how far to search, positive
     * @param limit the most candidates to return, positive
     * @return the candidates, at most {@code limit} of them
     */
    List<SensorCandidate> candidatesNear(
            ShipKey observer, WorldPoint origin, double radiusMetres, int limit);
}
