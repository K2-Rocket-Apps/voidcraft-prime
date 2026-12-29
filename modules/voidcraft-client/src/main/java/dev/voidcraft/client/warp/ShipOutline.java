package dev.voidcraft.client.warp;

/**
 * How wide and tall a ship is along her length, as the bridge demo Movie measures her ({@code movie.js outline}):
 * sixteen slices from her bow back, each its box's middle and half-size, widened to its neighbours' and smoothed, so
 * that the light of a Riptide lies close round her own shape.
 */
public final class ShipOutline {

    /** How many slices she is measured in. */
    public static final int SLICES = 16;

    private final int sx;
    private final int sy;
    private final int sz;
    /** Each slice's least and greatest x and y, in blocks from her box's corner; empty while the greatest is less. */
    private final double[][] boxes = new double[SLICES][];

    /**
     * @param sx her breadth, blocks
     * @param sy her height, blocks
     * @param sz her length, blocks
     */
    public ShipOutline(int sx, int sy, int sz) {
        if (sx <= 0 || sy <= 0 || sz <= 0) {
            throw new IllegalArgumentException("a ship has some size: " + sx + " x " + sy + " x " + sz);
        }
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
    }

    /**
     * One of her blocks.
     *
     * @param x blocks from her box's corner, to her model x
     * @param y blocks up from it
     * @param z blocks from it toward her bow
     */
    public void block(int x, int y, int z) {
        int i = Math.max(0, Math.min(SLICES - 1, (sz - 1 - z) * SLICES / sz));
        double[] b = boxes[i];
        if (b == null) {
            boxes[i] = new double[] {x, x + 1, y, y + 1};
            return;
        }
        b[0] = Math.min(b[0], x);
        b[1] = Math.max(b[1], x + 1);
        b[2] = Math.min(b[2], y);
        b[3] = Math.max(b[3], y + 1);
    }

    /** @return the slices, bow first, each {x, y, half width, half height} in metres from her box's middle */
    public float[] slices() {
        double[][] filled = new double[SLICES][];
        double[] last = null;
        for (double[] b : boxes) {
            if (b != null) {
                last = b;
                break;
            }
        }
        if (last == null) {
            last = new double[] {0, sx, 0, sy};
        }
        for (int i = 0; i < SLICES; i++) {
            last = boxes[i] == null ? last : boxes[i];
            filled[i] = last;
        }
        double[][] wide = new double[SLICES][4];
        for (int i = 0; i < SLICES; i++) {
            double[] a = filled[Math.max(0, i - 1)];
            double[] b = filled[i];
            double[] c = filled[Math.min(SLICES - 1, i + 1)];
            for (int k = 0; k < 4; k++) {
                wide[i][k] = k % 2 == 0 ? Math.min(b[k], Math.min(a[k], c[k])) : Math.max(b[k], Math.max(a[k], c[k]));
            }
        }
        double gap = 0.45 + Math.max(sx, Math.max(sy, sz)) * 0.004;
        float[] out = new float[SLICES * 4];
        for (int i = 0; i < SLICES; i++) {
            double[] f = new double[4];
            for (int k = 0; k < 4; k++) {
                f[k] = (wide[Math.max(0, i - 1)][k] + 2 * wide[i][k] + wide[Math.min(SLICES - 1, i + 1)][k]) / 4;
            }
            out[i * 4] = (float) ((f[0] + f[1] - sx) / 2);
            out[i * 4 + 1] = (float) ((f[2] + f[3] - sy) / 2);
            out[i * 4 + 2] = (float) ((f[1] - f[0]) / 2 + gap);
            out[i * 4 + 3] = (float) ((f[3] - f[2]) / 2 + gap);
        }
        return out;
    }
}
