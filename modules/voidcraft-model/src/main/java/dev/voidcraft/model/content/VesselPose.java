package dev.voidcraft.model.content;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a ship is and how big, as the server reads it from the Ship API this pass (ADR-0109 D11).
 *
 * <p>It never reaches a client. A client is told a direction and an apparent size derived from it.
 *
 * @param centre the world position of the middle of the ship's block extent
 * @param radiusMetres half the diagonal of that extent: the radius of a sphere that holds every block
 */
public record VesselPose(WorldPoint centre, double radiusMetres) {

    public VesselPose {
        Objects.requireNonNull(centre, "centre");
        if (!Double.isFinite(radiusMetres) || radiusMetres <= 0.0) {
            throw new IllegalArgumentException("radiusMetres must be positive and finite, got " + radiusMetres);
        }
    }
}
