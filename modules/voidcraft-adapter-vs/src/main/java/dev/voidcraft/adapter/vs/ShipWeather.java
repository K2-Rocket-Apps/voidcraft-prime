package dev.voidcraft.adapter.vs;

/** Residency of the projected weather sample, including the biome manager's neighbouring quart cells. */
public final class ShipWeather {
    private ShipWeather() { }

    @FunctionalInterface
    public interface Ready {
        boolean chunk(int x, int z);
    }

    public static boolean resident(int x, int z, Ready ready) {
        // BiomeManager selects among quart samples floor((position - 2) / 4) and its successor.
        for (int cx = (x - 2) >> 4; cx <= (x + 2) >> 4; cx++) {
            for (int cz = (z - 2) >> 4; cz <= (z + 2) >> 4; cz++) {
                if (!ready.chunk(cx, cz)) { return false; }
            }
        }
        return true;
    }

    public static boolean occluded(int x, int y, int z, int bottom) {
        return x == 0 && z == 0 && y == bottom - 1;
    }
}
