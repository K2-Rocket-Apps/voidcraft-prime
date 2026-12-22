package dev.voidcraft.model.planet;

import dev.voidcraft.model.space.DimensionKey;

/** Where rain and snow are, by world and by height. */
public final class WorldWeather {

    private WorldWeather() {
    }

    /** @return whether this world has a weather cycle at all */
    public static boolean hasWeather(DimensionKey dimension) {
        return true;
    }

    /**
     * @param dimension the world
     * @param y a height in it
     * @param buildTop the world's build top ({@code getMaxBuildHeight()})
     * @return how much of the world's rain or snow there is at that height, 0 to 1
     */
    public static double strength(DimensionKey dimension, double y, int buildTop) {
        return 1.0;
    }
}
