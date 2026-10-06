package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SystemDescriptor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Applies a content pack's celestial systems and bodies over a saved registry (ADR-0109 D3).
 *
 * <p>The pack is applied on every boot, so a world that saved its space data gains new content. Keys
 * the pack declares win. Everything that exists only in the save is kept and follows the pack's
 * entries in its saved order, so an upgrade never deletes content an operator added, and the saved
 * file keeps carrying what an earlier boot could not admit.
 *
 * <p>A key repeated within one side keeps its first occurrence.
 */
public final class RegistryMerge {

    /**
     * The merged registry content.
     *
     * @param systems the systems: the pack's, then the save-only ones
     * @param bodies the bodies: the pack's, then the save-only ones
     */
    public record Merged(List<SystemDescriptor> systems, List<CelestialBody> bodies) {

        public Merged {
            systems = List.copyOf(systems);
            bodies = List.copyOf(bodies);
        }
    }

    private RegistryMerge() {
    }

    /**
     * @param savedSystems the systems a saved registry holds, including any it refused
     * @param savedBodies the bodies a saved registry holds, including any it quarantined
     * @param packSystems the systems a pack declares
     * @param packBodies the bodies a pack declares
     * @return the content to load into the registry
     */
    public static Merged merge(
            List<SystemDescriptor> savedSystems,
            List<CelestialBody> savedBodies,
            List<SystemDescriptor> packSystems,
            List<CelestialBody> packBodies) {
        Objects.requireNonNull(savedSystems, "savedSystems");
        Objects.requireNonNull(savedBodies, "savedBodies");
        Objects.requireNonNull(packSystems, "packSystems");
        Objects.requireNonNull(packBodies, "packBodies");
        Map<CelestialKey, SystemDescriptor> systems = new LinkedHashMap<>();
        packSystems.forEach(system -> systems.putIfAbsent(system.key(), system));
        savedSystems.forEach(system -> systems.putIfAbsent(system.key(), system));
        Map<CelestialKey, CelestialBody> bodies = new LinkedHashMap<>();
        packBodies.forEach(body -> bodies.putIfAbsent(body.key(), body));
        savedBodies.forEach(body -> bodies.putIfAbsent(body.key(), body));
        return new Merged(List.copyOf(systems.values()), List.copyOf(bodies.values()));
    }
}
