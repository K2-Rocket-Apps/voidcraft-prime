package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a planetary interception flies her this tick (ADR-0181): the aim point on the body's predicted track that the
 * planet runtime solved, and the cruise it may be flown at. A fixed world point, because the body comes to it; the
 * runtime re-solves it as the body moves and she flies, so the aim drifts only as the prediction is refined.
 *
 * @param aim the world point to bring her position to
 * @param cruiseMetresPerSecond the fastest she is flown toward it
 */
public record InterceptAim(WorldPoint aim, double cruiseMetresPerSecond) {
    public InterceptAim {
        Objects.requireNonNull(aim, "aim");
        if (!Double.isFinite(aim.x()) || !Double.isFinite(aim.y()) || !Double.isFinite(aim.z())
                || !Double.isFinite(cruiseMetresPerSecond) || cruiseMetresPerSecond <= 0) {
            throw new IllegalArgumentException("invalid interception aim");
        }
    }
}
