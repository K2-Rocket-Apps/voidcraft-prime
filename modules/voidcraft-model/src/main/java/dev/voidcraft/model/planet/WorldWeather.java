package dev.voidcraft.model.planet;

import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.DimensionKey;

/**
 * Where rain and snow are, by world and by height.
 *
 * <p>Minecraft keeps one weather for the whole server and gives it to every world, at every height. Space has no air
 * and Luna none worth the name; Mars's is too thin and dry for rain or snow, and its dust haze is in its biome's own
 * fog. So those worlds have no weather cycle, and over a world that has one the rain thins out above its highest land:
 * from y 300 to y 400 over Earth.
 */
public final class WorldWeather {

    /** Rain starts to thin out this far below the world's build top. */
    public static final int FADE_BELOW_TOP = 20;

    /** Rain is gone this far above the world's build top. */
    public static final int GONE_ABOVE_TOP = 80;

    private WorldWeather() {
    }

    /** @return whether this world has a weather cycle at all */
    public static boolean hasWeather(DimensionKey dimension) {
        return !DimensionGravity.SPACE.equals(dimension) && PlanetProfiles.bySurface(dimension).isEmpty();
    }

    /**
     * @param dimension the world
     * @param y a height in it
     * @param buildTop the world's build top ({@code getMaxBuildHeight()})
     * @return how much of the world's rain or snow there is at that height, 0 to 1
     */
    public static double strength(DimensionKey dimension, double y, int buildTop) {
        if (!hasWeather(dimension)) {
            return 0.0;
        }
        double left = (buildTop + GONE_ABOVE_TOP - y) / (GONE_ABOVE_TOP + FADE_BELOW_TOP);
        return Math.max(0.0, Math.min(1.0, left));
    }
}
