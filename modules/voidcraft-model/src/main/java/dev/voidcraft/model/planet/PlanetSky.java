package dev.voidcraft.model.planet;

import dev.voidcraft.model.space.DimensionKey;

/**
 * What Minecraft's own sun and moon become over a planet surface (ADR-0176 D7): the Sun at the size it has from there,
 * and no Earth moon. Luna is as far from the Sun as Earth is; Mars is {@value #MARS_SUN_DISTANCE} times as far.
 */
public final class PlanetSky {

    /** Mars's mean distance from the Sun, in Earth's. */
    public static final double MARS_SUN_DISTANCE = 1.524;

    private PlanetSky() {
    }

    /** @return how large the Sun is drawn in this world, against how large it is over Earth */
    public static double sunScale(DimensionKey dimension) {
        return PlanetProfiles.MARS.surface().equals(dimension) ? 1.0 / MARS_SUN_DISTANCE : 1.0;
    }

    /** @return how large Earth's moon is drawn in this world, against how large it is over Earth */
    public static double moonScale(DimensionKey dimension) {
        return PlanetProfiles.bySurface(dimension).isPresent() ? 0.0 : 1.0;
    }
}
