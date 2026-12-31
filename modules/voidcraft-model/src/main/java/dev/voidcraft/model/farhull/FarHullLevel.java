package dev.voidcraft.model.farhull;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Arrays;
import java.util.Objects;

/**
 * One level of detail of a far hull's outer surface (Issue #999): greedy-merged axis-aligned quads over a grid of
 * cubic cells laid on the hull's ship-local block extent. Only faces of a solid cell that meet empty space reachable
 * from outside the hull are here, so nothing of an interior is in it.
 *
 * <p>A quad lies on the boundary plane {@code d} of axis {@code a = face / 2} (0 x, 1 y, 2 z), faces toward
 * {@code -a} when {@code face} is even and {@code +a} when odd, and covers cells {@code [u0, u0 + w)} by
 * {@code [v0, v0 + h)} of the two other axes taken in the order {@code u = (a + 1) % 3}, {@code v = (a + 2) % 3}.
 * Its colour indexes {@link #palette()}: {@code 0x00RRGGBB}, with {@link #LIT} set for lamps, windows and engines.
 *
 * <p>Immutable: the arrays are copied in and never handed out.
 */
public final class FarHullLevel {

    /** The most cells a grid has on a side. */
    public static final int MAX_SIZE = 128;
    /** The most colours one level names. */
    public static final int MAX_PALETTE = 63;
    /** The most quads one level holds. */
    public static final int MAX_QUADS = 32_768;
    /** Palette bit: the colour glows (a lamp, a window, an engine). */
    public static final int LIT = 1 << 24;

    private final int level;
    private final ModelPoint origin;
    private final float cellSize;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int[] palette;
    private final int[] quads;

    /**
     * @param level 0 (finest), 1 or 2
     * @param origin the ship-local corner the grid starts at
     * @param cellSize metres on a side of one cell, positive
     * @param sizeX cells along x, 1 to {@link #MAX_SIZE}
     * @param sizeY cells along y
     * @param sizeZ cells along z
     * @param palette 1 to {@link #MAX_PALETTE} colours
     * @param quads two ints a quad, as {@link #packA} and {@link #packB} make them
     */
    public FarHullLevel(int level, ModelPoint origin, float cellSize, int sizeX, int sizeY, int sizeZ, int[] palette,
            int[] quads) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(quads, "quads");
        if (level < 0 || level > 2) {
            throw new IllegalArgumentException("level must be 0, 1 or 2");
        }
        if (!(cellSize > 0) || !Float.isFinite(cellSize)) {
            throw new IllegalArgumentException("cell size must be positive and finite");
        }
        for (int size : new int[] {sizeX, sizeY, sizeZ}) {
            if (size < 1 || size > MAX_SIZE) {
                throw new IllegalArgumentException("grid size out of range: " + size);
            }
        }
        if (palette.length < 1 || palette.length > MAX_PALETTE) {
            throw new IllegalArgumentException("palette holds 1 to " + MAX_PALETTE + " colours");
        }
        for (int colour : palette) {
            if ((colour & ~(LIT | 0xffffff)) != 0) {
                throw new IllegalArgumentException("palette entry has unknown bits");
            }
        }
        if (quads.length % 2 != 0 || quads.length / 2 > MAX_QUADS) {
            throw new IllegalArgumentException("quads must be pairs, at most " + MAX_QUADS);
        }
        this.level = level;
        this.origin = origin;
        this.cellSize = cellSize;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = palette.clone();
        this.quads = quads.clone();
        int[] sizes = {sizeX, sizeY, sizeZ};
        for (int i = 0; i < quadCount(); i++) {
            if (face(i) > 5) {
                throw new IllegalArgumentException("quad " + i + " has no face " + face(i));
            }
            int a = axis(i);
            int u = (a + 1) % 3;
            int v = (a + 2) % 3;
            if (plane(i) > sizes[a] || w(i) < 1 || h(i) < 1 || u0(i) + w(i) > sizes[u] || v0(i) + h(i) > sizes[v]
                    || colour(i) >= palette.length) {
                throw new IllegalArgumentException("quad " + i + " lies outside its grid or palette");
            }
        }
    }

    /** First int of a quad: face (3 bits), plane, u0 and v0 (8 bits each). */
    public static int packA(int face, int plane, int u0, int v0) {
        if (face < 0 || face > 5 || plane < 0 || plane > 255 || u0 < 0 || u0 > 255 || v0 < 0 || v0 > 255) {
            throw new IllegalArgumentException("quad field out of range");
        }
        return face << 24 | plane << 16 | u0 << 8 | v0;
    }

    /** Second int of a quad: w, h (8 bits each) and colour (6 bits). */
    public static int packB(int w, int h, int colour) {
        if (w < 1 || w > 255 || h < 1 || h > 255 || colour < 0 || colour >= MAX_PALETTE) {
            throw new IllegalArgumentException("quad field out of range");
        }
        return w << 16 | h << 8 | colour;
    }

    public int level() { return level; }

    public ModelPoint origin() { return origin; }

    public float cellSize() { return cellSize; }

    public int sizeX() { return sizeX; }

    public int sizeY() { return sizeY; }

    public int sizeZ() { return sizeZ; }

    /** @return a copy of the palette */
    public int[] palette() { return palette.clone(); }

    /** @return the number of colours, without a copy */
    public int paletteCount() { return palette.length; }

    /** @return colour {@code index} */
    public int paletteColour(int index) { return palette[index]; }

    public int quadCount() { return quads.length / 2; }

    public int face(int quad) { return quads[2 * quad] >>> 24 & 7; }

    public int axis(int quad) { return face(quad) / 2; }

    /** @return whether quad faces the positive direction of its axis */
    public boolean positive(int quad) { return (face(quad) & 1) == 1; }

    public int plane(int quad) { return quads[2 * quad] >>> 16 & 255; }

    public int u0(int quad) { return quads[2 * quad] >>> 8 & 255; }

    public int v0(int quad) { return quads[2 * quad] & 255; }

    public int w(int quad) { return quads[2 * quad + 1] >>> 16 & 255; }

    public int h(int quad) { return quads[2 * quad + 1] >>> 8 & 255; }

    public int colour(int quad) { return quads[2 * quad + 1] & 63; }

    /** @return the raw first int of a quad */
    public int rawA(int quad) { return quads[2 * quad]; }

    /** @return the raw second int of a quad */
    public int rawB(int quad) { return quads[2 * quad + 1]; }

    /** @return the bounding sphere radius of the grid, metres */
    public double radius() {
        double x = sizeX * (double) cellSize;
        double y = sizeY * (double) cellSize;
        double z = sizeZ * (double) cellSize;
        return 0.5 * Math.sqrt(x * x + y * y + z * z);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FarHullLevel that && level == that.level && origin.equals(that.origin)
                && cellSize == that.cellSize && sizeX == that.sizeX && sizeY == that.sizeY && sizeZ == that.sizeZ
                && Arrays.equals(palette, that.palette) && Arrays.equals(quads, that.quads);
    }

    @Override
    public int hashCode() {
        return Objects.hash(level, origin, cellSize, sizeX, sizeY, sizeZ, Arrays.hashCode(palette),
                Arrays.hashCode(quads));
    }

    @Override
    public String toString() {
        return "FarHullLevel[L" + level + " " + sizeX + "x" + sizeY + "x" + sizeZ + " cell=" + cellSize + " quads="
                + quadCount() + " colours=" + palette.length + "]";
    }
}
