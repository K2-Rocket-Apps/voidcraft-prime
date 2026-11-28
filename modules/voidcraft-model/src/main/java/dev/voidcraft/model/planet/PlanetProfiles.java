package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import java.util.Optional;

/**
 * The surface profiles that ship with Voidcraft (ADR-0176). This is the one table gravity, flight bands and terrain
 * read: {@code vs_dimension_parameters} data for these worlds is checked against it by a test, not maintained by hand.
 *
 * <p>Air: Mars's open air is about 610 Pa of carbon dioxide, Luna has none; neither is breathable.
 *
 * <p>Relief is the body's real range from the terrain sources: MOLA for Mars (areoid reference, -8,206 m in Hellas
 * to 21,181 m on Olympus Mons) and LOLA for the Moon (1,737.4 km sphere, -8,982 m to 10,686 m).
 */
public final class PlanetProfiles {

    /**
     * The Moon: real 1,737.4 km radius, 1.62 m/s² (0.165 g), airless. Drawn at 1 km in space, beside Earth, and mapped
     * proportionally onto its 39.5 km surface (owner's choice, ADR-0176 D5a option 1).
     */
    public static final PlanetProfile LUNA = new PlanetProfile("luna",
            new CelestialKey("voidcraft", "sol/earth/luna"), new DimensionKey("voidcraft", "luna"),
            1_737_400, 1.0, 0.165, -256, 640, 0.0, -8_982, 10_686, 0, 0, 3.0, 0x4C554E41L, 1_000);

    /** Mars: real 3,389.5 km radius, 3.72 m/s² (0.379 g), a thin atmosphere drawn 30 per mille of R thick. */
    public static final PlanetProfile MARS = new PlanetProfile("mars",
            new CelestialKey("voidcraft", "sol/mars"), new DimensionKey("voidcraft", "mars"),
            3_389_500, 1.0, 0.379, -256, 1024, 226.2, -8_206, 21_181, 2_314, 610, 2.0, 0x4D415253L, 0);

    private static final List<PlanetProfile> ALL = List.of(LUNA, MARS);

    private PlanetProfiles() {
    }

    /** @return every shipped profile */
    public static List<PlanetProfile> all() {
        return ALL;
    }

    /** @return the profile generating this surface dimension, if any */
    public static Optional<PlanetProfile> bySurface(DimensionKey dimension) {
        return ALL.stream().filter(p -> p.surface().equals(dimension)).findFirst();
    }

    /** @return the profile for this body, if any */
    public static Optional<PlanetProfile> byBody(CelestialKey body) {
        return ALL.stream().filter(p -> p.body().equals(body)).findFirst();
    }

    /** @return the profile with this id, if any */
    public static Optional<PlanetProfile> byId(String id) {
        return ALL.stream().filter(p -> p.id().equals(id)).findFirst();
    }
}
