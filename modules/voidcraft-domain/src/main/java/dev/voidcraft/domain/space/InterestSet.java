package dev.voidcraft.domain.space;

import dev.voidcraft.model.celestial.CelestialProjection;
import java.util.List;
import java.util.Objects;

/**
 * One observer's interest: the objects they are told about, and how many were visible before the
 * cap was applied.
 *
 * <p>Carrying the pre-cap count here rather than recomputing it means the truncation figure a
 * client is shown costs nothing: the sort has already happened, and the number is the length of
 * the list before it was cut.
 *
 * @param bodies the projected objects, largest apparent size first
 * @param visible how many objects passed the visibility floor before the cap
 */
public record InterestSet(List<CelestialProjection> bodies, int visible) {

    public InterestSet {
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        if (visible < bodies.size()) {
            throw new IllegalArgumentException(
                    "visible " + visible + " is fewer than the " + bodies.size()
                            + " projections built from it");
        }
    }

    /** @return how many visible objects were dropped to stay inside the cap */
    public int truncated() {
        return visible - bodies.size();
    }

    /** @return how many objects the observer is told about */
    public int size() {
        return bodies.size();
    }
}
