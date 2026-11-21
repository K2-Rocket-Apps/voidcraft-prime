package dev.voidcraft.model.block;

/**
 * One box in a block's movement collision shape, relative to that block's cell origin.
 * Bounds may extend outside the unit cell (a fence, for example, is taller than one cell).
 */
public record BlockCollisionBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

    /** An ordinary full cube. */
    public static final BlockCollisionBox FULL_CELL = new BlockCollisionBox(0, 0, 0, 1, 1, 1);

    public BlockCollisionBox {
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
                || minX >= maxX || minY >= maxY || minZ >= maxZ) {
            throw new IllegalArgumentException("collision box must have finite bounds and positive volume");
        }
    }
}
