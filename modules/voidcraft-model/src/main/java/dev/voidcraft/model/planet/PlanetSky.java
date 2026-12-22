package dev.voidcraft.model.planet;

import dev.voidcraft.model.space.DimensionKey;

/** What Minecraft's own sun and moon become over a planet surface. */
public final class PlanetSky {

    private PlanetSky() {
    }

    /** @return how large the Sun is drawn in this world, against how large it is over Earth */
    public static double sunScale(DimensionKey dimension) {
        return 1.0;
    }

    /** @return how large Earth's moon is drawn in this world, against how large it is over Earth */
    public static double moonScale(DimensionKey dimension) {
        return 1.0;
    }
}
