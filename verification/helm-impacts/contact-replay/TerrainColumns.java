package dev.voidcraft.verification.contact;

import java.util.Objects;

/** The server survey and the solver use the same inclusive range of resident chunks. */
public record TerrainColumns(int firstX, int lastX, int firstZ, int lastZ) {
    public TerrainColumns {
        if (lastX < firstX || lastZ < firstZ) throw new IllegalArgumentException("empty terrain range");
        int width = Math.subtractExact(end(lastX), Math.multiplyExact(firstX, 16));
        int depth = Math.subtractExact(end(lastZ), Math.multiplyExact(firstZ, 16));
        Math.multiplyExact(width, depth);
    }

    private static int end(int last) { return Math.multiplyExact(Math.addExact(last, 1), 16); }
    public int minX() { return firstX * 16; }
    public int minZ() { return firstZ * 16; }
    public int maxX() { return end(lastX); }
    public int maxZ() { return end(lastZ); }
    private int width() { return maxX() - minX(); }
    public int count() { return width() * (maxZ() - minZ()); }
    public int x(int i) { return minX() + Objects.checkIndex(i, count()) % width(); }
    public int z(int i) { return minZ() + Objects.checkIndex(i, count()) / width(); }
}
