package dev.voidcraft.client.warp;

import java.util.Arrays;

/**
 * Keeps coloured faces until all are in, and gives them on with the farthest first, for a picture that may not write
 * how deep it is. Its room is made once and used again for every frame.
 */
public final class FarFirst implements OutsidePlain.Faces {

    /** Numbers in a corner: where it is, and its colour. */
    private static final int CORNER = 7;

    private final float[] corners;
    /** How far off a face is, and below that its number. */
    private final long[] order;
    private int at;

    /** @param most the most faces it keeps; more are left out */
    public FarFirst(int most) {
        corners = new float[most * 4 * CORNER];
        order = new long[most];
    }

    @Override
    public void corner(double x, double y, double z, float red, float green, float blue, float alpha) {
        if (at == corners.length) {
            return;
        }
        corners[at++] = (float) x;
        corners[at++] = (float) y;
        corners[at++] = (float) z;
        corners[at++] = red;
        corners[at++] = green;
        corners[at++] = blue;
        corners[at++] = alpha;
    }

    /**
     * Writes every face it was given, the farthest first, and forgets them.
     *
     * @param faces where they go
     */
    public void write(OutsidePlain.Faces faces) {
        int count = at / (4 * CORNER);
        at = 0;
        for (int i = 0; i < count; i++) {
            float x = middle(i, 0);
            float y = middle(i, 1);
            float z = middle(i, 2);
            order[i] = (long) Float.floatToIntBits(x * x + y * y + z * z) << 32 | i;
        }
        Arrays.sort(order, 0, count);
        for (int i = count - 1; i >= 0; i--) {
            int from = (int) order[i] * 4 * CORNER;
            for (int corner = from; corner < from + 4 * CORNER; corner += CORNER) {
                faces.corner(corners[corner], corners[corner + 1], corners[corner + 2], corners[corner + 3],
                        corners[corner + 4], corners[corner + 5], corners[corner + 6]);
            }
        }
    }

    private float middle(int face, int axis) {
        int from = face * 4 * CORNER + axis;
        return corners[from] + corners[from + CORNER] + corners[from + 2 * CORNER] + corners[from + 3 * CORNER];
    }
}
