package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Where celestial bodies are, as navigation reads them (ADR-0169 D5): the celestial registry's pure ephemeris
 * (ADR-0025 D4) and each system's projection into {@code voidcraft:space} (ADR-0025 D3). Read only; nothing here
 * loads a chunk or simulates anything, so a query about a system nobody is in costs a few multiplications.
 */
public interface NavigationSpace {

    /**
     * @param body a body key
     * @param tick the celestial tick
     * @return where it is in {@code voidcraft:space}, in world metres; empty when the registry cannot place it
     */
    Optional<WorldPoint> worldPositionOf(CelestialKey body, long tick);

    /**
     * @param body a body key
     * @param tick the celestial tick
     * @return where it is in registry metres; empty when the registry cannot place it
     */
    Optional<CelestialPoint> registryPositionOf(CelestialKey body, long tick);

    /**
     * @param system a system key
     * @return its descriptor; empty when the registry has no such system
     */
    Optional<SystemDescriptor> system(CelestialKey system);

    /** No space at all: every body is unplaceable. A server whose space did not start, and tests, use it. */
    NavigationSpace NONE = new NavigationSpace() {
        @Override
        public Optional<WorldPoint> worldPositionOf(CelestialKey body, long tick) {
            return Optional.empty();
        }

        @Override
        public Optional<CelestialPoint> registryPositionOf(CelestialKey body, long tick) {
            return Optional.empty();
        }

        @Override
        public Optional<SystemDescriptor> system(CelestialKey system) {
            return Optional.empty();
        }
    };

    /**
     * The registry read through the layout.
     *
     * @param registry the registry
     * @param layout the space dimension's sector layout
     * @return the view
     */
    static NavigationSpace of(CelestialRegistry registry, SectorLayout layout) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(layout, "layout");
        return new NavigationSpace() {
            @Override
            public Optional<WorldPoint> worldPositionOf(CelestialKey body, long tick) {
                var result = registry.worldPositionOf(body, tick, layout);
                return result.isAvailable() ? Optional.of(result.orElseThrow()) : Optional.empty();
            }

            @Override
            public Optional<CelestialPoint> registryPositionOf(CelestialKey body, long tick) {
                var result = registry.positionOf(body, tick);
                return result.isAvailable() ? Optional.of(result.orElseThrow()) : Optional.empty();
            }

            @Override
            public Optional<SystemDescriptor> system(CelestialKey system) {
                return registry.system(system);
            }
        };
    }
}
