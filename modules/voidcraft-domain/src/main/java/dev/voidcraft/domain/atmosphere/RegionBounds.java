package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.RegionKey;

/**
 * The axis-aligned box of stored regions: the line between ship space and open vacuum.
 *
 * <p>Air connected to any face leaving this box is exterior. Unstored regions inside it are
 * implicit all-air space that compartments may span — a hold larger than one region has interior
 * regions no block ever touched — while unstored regions outside it are simply vacuum. The box is
 * derived from the grid, never authored.
 *
 * @param minX smallest stored region x
 * @param minY smallest stored region y
 * @param minZ smallest stored region z
 * @param maxX largest stored region x
 * @param maxY largest stored region y
 * @param maxZ largest stored region z
 */
public record RegionBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public RegionBounds {
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("inverted region bounds");
        }
    }

    /**
     * Whether a region lies inside the box.
     *
     * @param region the region
     * @return true when inside
     */
    public boolean contains(RegionKey region) {
        return region.x() >= minX && region.x() <= maxX
                && region.y() >= minY && region.y() <= maxY
                && region.z() >= minZ && region.z() <= maxZ;
    }

    /** Regions along x. */
    public int spanX() {
        return maxX - minX + 1;
    }

    /** Regions along y. */
    public int spanY() {
        return maxY - minY + 1;
    }

    /** Regions along z. */
    public int spanZ() {
        return maxZ - minZ + 1;
    }

    /** Regions in the box. */
    public long volumeRegions() {
        return (long) spanX() * spanY() * spanZ();
    }
}
