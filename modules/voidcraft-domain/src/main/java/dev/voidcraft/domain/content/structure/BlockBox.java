package dev.voidcraft.domain.content.structure;

/**
 * An inclusive box of cells, in offsets from an object's centre block.
 *
 * @param minX the lowest {@code x}
 * @param minY the lowest {@code y}
 * @param minZ the lowest {@code z}
 * @param maxX the highest {@code x}
 * @param maxY the highest {@code y}
 * @param maxZ the highest {@code z}
 */
public record BlockBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public BlockBox {
        if (maxX < minX || maxY < minY || maxZ < minZ) {
            throw new IllegalArgumentException("a box's maximum is below its minimum: (" + minX + ", " + minY + ", "
                    + minZ + ") to (" + maxX + ", " + maxY + ", " + maxZ + ")");
        }
    }

    /**
     * @param x a cell's {@code x}
     * @param y a cell's {@code y}
     * @param z a cell's {@code z}
     * @return whether the cell is inside the box, its faces included
     */
    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** @return how many cells the box holds */
    public long volume() {
        return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }
}
