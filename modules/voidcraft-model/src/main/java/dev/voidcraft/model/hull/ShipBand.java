package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.ModelPoint;

/** Block addresses shared by ship levels. A coordinate alone never identifies a ship. */
public final class ShipBand {

    public static final int ORIGIN_XZ = 12_582_912;
    public static final int HALF = 262_144;
    public static final int MIN_Y = 1024;
    public static final int HEIGHT = 512;
    public static final ModelPoint PIVOT = new ModelPoint(ORIGIN_XZ, MIN_Y + HEIGHT / 2, ORIGIN_XZ);

    private ShipBand() {
    }

    /** Both horizontal ranges and the height range are half open. */
    public static boolean contains(int x, int y, int z) {
        return y >= MIN_Y && y < MIN_Y + HEIGHT
                && x >= ORIGIN_XZ - HALF && x < ORIGIN_XZ + HALF
                && z >= ORIGIN_XZ - HALF && z < ORIGIN_XZ + HALF;
    }
}
