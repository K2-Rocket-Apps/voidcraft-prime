package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SpaceTransition;
import java.util.List;
import java.util.Objects;

/**
 * Everything ADR-0025 persists: the celestial registry and the transitions that were in flight.
 *
 * <p>The two travel together because recovery needs both. A transition names sectors, and a
 * sector only means something against the layout the registry was written under; splitting them
 * into two files would make a half-restored pair possible.
 *
 * <p>Ship residency is deliberately <b>not</b> here. Where a hull is comes from the hull, through
 * the Ship API, on the tick it loads — persisting a second copy would create a second truth that
 * could disagree with the first. What must survive a restart is only what the world cannot
 * re-derive: the registry's content, and the fact that a move was half-finished.
 *
 * @param layoutSpanMetres the sector span the sectors in this file were computed under
 * @param layoutMaxIndexMagnitude the lattice size those sectors were valid in
 * @param systems the registered systems
 * @param bodies the registered bodies, in registration order
 * @param transitions the transitions that had not reached a terminal stage
 */
public record SpaceSnapshot(
        long layoutSpanMetres,
        int layoutMaxIndexMagnitude,
        List<SystemDescriptor> systems,
        List<CelestialBody> bodies,
        List<SpaceTransition> transitions) {

    public SpaceSnapshot {
        systems = List.copyOf(Objects.requireNonNull(systems, "systems"));
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        transitions = List.copyOf(Objects.requireNonNull(transitions, "transitions"));
        if (layoutSpanMetres <= 0) {
            throw new IllegalArgumentException(
                    "layoutSpanMetres must be positive, got " + layoutSpanMetres);
        }
        if (layoutMaxIndexMagnitude < 0) {
            throw new IllegalArgumentException(
                    "layoutMaxIndexMagnitude must not be negative, got "
                            + layoutMaxIndexMagnitude);
        }
    }
}
