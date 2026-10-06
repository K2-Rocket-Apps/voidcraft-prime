package dev.voidcraft.replication.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SpaceTransition;
import java.util.List;
import java.util.Objects;

/**
 * Everything about space a world save holds: the registry's systems and bodies (quarantined bodies
 * included) and the transitions that had not settled.
 *
 * <p>This is the persistence-neutral form. The composition root turns it into the persistence
 * module's {@code SpaceSnapshot} with the sector lattice it runs under; replication never sees the
 * file format.
 *
 * @param systems the registered systems
 * @param bodies the admitted bodies, followed by any quarantined ones
 * @param transitions the transitions that were not terminal
 */
public record SpaceContents(
        List<SystemDescriptor> systems, List<CelestialBody> bodies, List<SpaceTransition> transitions) {

    public SpaceContents {
        systems = List.copyOf(Objects.requireNonNull(systems, "systems"));
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        transitions = List.copyOf(Objects.requireNonNull(transitions, "transitions"));
    }
}
