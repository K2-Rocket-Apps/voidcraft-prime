package dev.voidcraft.contract.space;

import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What one observer is sent about space: a bounded list of directions and apparent sizes, and how
 * many objects were left out to stay inside that bound.
 *
 * <p><b>Nothing here lets a client choose where it is.</b> There is no registry coordinate, no
 * sector index, and no ship position: each entry is a unit direction, an angular size, a
 * projected distance, and a level of detail. ADR-0025 D8 requires that a client be able to draw
 * the sky and unable to name a destination, and a projection that carried a celestial point would
 * break the second half of that.
 *
 * <p>{@code truncated} is disclosed on purpose. A client that knows the list was cut can say "and
 * more" rather than presenting a bounded list as a complete one.
 *
 * @param available whether the observer is entitled to a sky at all
 * @param revision the registry revision this projection was built from, zero when omitted
 * @param bodies the projected objects, largest apparent size first
 * @param truncated how many visible objects were dropped to stay inside the cap
 * @param galaxy ADR-0194: the chart root (a galaxy) of the system nearest the observer, so the client draws that
 *     galaxy's sky; empty when the server names none. A galaxy is not a destination (the planner refuses one), so
 *     naming the one she stands in names nothing she could go to
 */
public record SkyProjection(
        boolean available, long revision, List<CelestialProjection> bodies, int truncated,
        Optional<CelestialKey> galaxy) {

    public SkyProjection {
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        Objects.requireNonNull(galaxy, "galaxy");
        if (!available && (revision != 0L || !bodies.isEmpty() || truncated != 0 || galaxy.isPresent())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (revision < 0L || truncated < 0) {
            throw new IllegalArgumentException("projection counts must not be negative");
        }
    }

    /** A sky that names no galaxy, as every sky was before ADR-0194. */
    public SkyProjection(boolean available, long revision, List<CelestialProjection> bodies, int truncated) {
        this(available, revision, bodies, truncated, Optional.empty());
    }

    /**
     * An omitted projection: an observer the server does not place receives this, not a partial
     * sky.
     *
     * @return no revision, no bodies, no truncation count
     */
    public static SkyProjection omitted() {
        return new SkyProjection(false, 0L, List.of(), 0);
    }
}
