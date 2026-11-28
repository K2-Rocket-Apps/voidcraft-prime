package dev.voidcraft.adapter.fabric.planet;

import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.SurfaceSource;
import java.util.Objects;
import java.util.function.Function;

/**
 * The chunk generator's one way to a planet's columns (ADR-0176 D4). The composition root installs the provider at
 * start-up; this adapter never opens terrain files or names the domain.
 */
public final class PlanetSurfaces {

    private static volatile Function<PlanetProfile, SurfaceSource> provider;

    private PlanetSurfaces() {
    }

    /** Called once by the composition root. */
    public static void install(Function<PlanetProfile, SurfaceSource> source) {
        provider = Objects.requireNonNull(source, "source");
    }

    static SurfaceSource of(PlanetProfile profile) {
        Function<PlanetProfile, SurfaceSource> p = provider;
        if (p == null) {
            throw new IllegalStateException("no planet surface provider is installed (bootstrap composes it)");
        }
        return p.apply(profile);
    }
}
