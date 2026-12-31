package dev.voidcraft.model.hull;

/** Inclusive bounds in the ship level. The same coordinates may belong to many different ships. */
public record CellBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public CellBox {
        if (!ShipBand.contains(minX, minY, minZ) || !ShipBand.contains(maxX, maxY, maxZ)
                || minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("invalid ship cell bounds");
        }
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }
}
