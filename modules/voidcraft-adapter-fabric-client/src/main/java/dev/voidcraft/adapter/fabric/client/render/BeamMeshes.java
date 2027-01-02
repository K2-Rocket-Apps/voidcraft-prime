package dev.voidcraft.adapter.fabric.client.render;

/**
 * The shapes the tractor's and the transporter's beams are drawn with, three numbers a corner, three corners a
 * triangle. Pure.
 */
public final class BeamMeshes {

    private static final int[][] SQUARE = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};

    private BeamMeshes() {
    }

    /** A box from -1 to 1 across and 0 to 1 along, its faces seen from outside. */
    public static float[] box() {
        float[] all = new float[108];
        int n = 0;
        for (int axis = 0; axis < 3; axis++) {
            for (int side = -1; side <= 1; side += 2) {
                for (int[] corner : SQUARE) {
                    float[] at = new float[3];
                    at[axis] = side;
                    at[(axis + 1) % 3] = corner[0] * side;
                    at[(axis + 2) % 3] = corner[1];
                    all[n++] = at[0];
                    all[n++] = at[1];
                    all[n++] = at[2] * 0.5f + 0.5f;
                }
            }
        }
        return all;
    }

    /** Squares that know only their corner, and in the third number which of them they are. */
    public static float[] squares(int many) {
        float[] all = new float[many * 18];
        for (int i = 0; i < many * 6; i++) {
            all[i * 3] = SQUARE[i % 6][0];
            all[i * 3 + 1] = SQUARE[i % 6][1];
            all[i * 3 + 2] = i / 6;
        }
        return all;
    }

    /** A ball of radius 1, three numbers a corner, three corners a triangle. */
    public static float[] ball(int around, int down) {
        float[] corners = new float[around * down * 18];
        int n = 0;
        int[][] square = {{0, 0}, {1, 0}, {1, 1}, {0, 0}, {1, 1}, {0, 1}};
        for (int j = 0; j < down; j++) {
            for (int i = 0; i < around; i++) {
                for (int[] corner : square) {
                    double theta = Math.PI * (j + corner[1]) / down;
                    double phi = 2.0 * Math.PI * (i + corner[0]) / around;
                    corners[n++] = (float) (Math.sin(theta) * Math.cos(phi));
                    corners[n++] = (float) Math.cos(theta);
                    corners[n++] = (float) (Math.sin(theta) * Math.sin(phi));
                }
            }
        }
        return corners;
    }
}
