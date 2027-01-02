package dev.voidcraft.engine.solver;

/**
 * How deep two blocks are in each other. A crushed block is the box that is left of it: a cube whose pushed-in face has
 * moved in by some quarters. Depth is the least the two would have to move to be apart.
 */
final class Boxes {

    /** The axis of each face, in the order of BlockFacing: 0 for x, 1 for y, 2 for z. */
    static final int[] AXIS = {1, 1, 2, 2, 0, 0};
    /** Which way each face looks along its axis. */
    static final int[] SIDE = {-1, 1, -1, 1, -1, 1};
    /** The face that looks down each axis. The one that looks up it is the next one. */
    static final int[] LOW = {4, 0, 2};

    private Boxes() {
    }

    /** Half the size of what is left of a block along an axis, for a packed depth. */
    static double half(int depth, int axis) {
        return depth != 0 && AXIS[depth >> 3] == axis ? 0.5 - (depth & 7) * 0.125 : 0.5;
    }

    /** How far the middle of what is left has moved along an axis. */
    static double middle(int depth, int axis) {
        return depth != 0 && AXIS[depth >> 3] == axis ? -(depth & 7) * 0.125 * SIDE[depth >> 3] : 0.0;
    }

    /**
     * How deep block a is in block b, below zero when they are apart.
     *
     * @param dx the middle of the whole block a from the middle of the whole block b, in b's axes, and so on
     * @param r  turns a's axes into b's
     */
    static double deep(int depthA, int depthB, double dx, double dy, double dz, double[] r) {
        return contact(depthA, depthB, dx, dy, dz, r).depth();
    }

    /** The least overlap and whether its separating axis points up from the second block. */
    record Contact(double depth, boolean down) {
    }

    static Contact contact(int depthA, int depthB, double dx, double dy, double dz, double[] r) {
        double a0 = half(depthA, 0);
        double a1 = half(depthA, 1);
        double a2 = half(depthA, 2);
        double b0 = half(depthB, 0);
        double b1 = half(depthB, 1);
        double b2 = half(depthB, 2);
        double x = dx - middle(depthB, 0);
        double y = dy - middle(depthB, 1);
        double z = dz - middle(depthB, 2);
        if (depthA != 0) {
            int axis = AXIS[depthA >> 3];
            double moved = middle(depthA, axis);
            x += r[axis] * moved;
            y += r[3 + axis] * moved;
            z += r[6 + axis] * moved;
        }
        double least = b0 + a0 * Math.abs(r[0]) + a1 * Math.abs(r[1]) + a2 * Math.abs(r[2]) - Math.abs(x);
        double vertical = b1 + a0 * Math.abs(r[3]) + a1 * Math.abs(r[4]) + a2 * Math.abs(r[5]) - Math.abs(y);
        least = Math.min(least, b2 + a0 * Math.abs(r[6]) + a1 * Math.abs(r[7]) + a2 * Math.abs(r[8]) - Math.abs(z));
        boolean down = vertical < least && y > 0;
        least = Math.min(least, vertical);
        for (int axis = 0; axis < 3 && least > 0.0; axis++) {
            double nx = r[axis];
            double ny = r[3 + axis];
            double nz = r[6 + axis];
            double own = axis == 0 ? a0 : axis == 1 ? a1 : a2;
            double along = x * nx + y * ny + z * nz;
            double gap = own + b0 * Math.abs(nx) + b1 * Math.abs(ny) + b2 * Math.abs(nz) - Math.abs(along);
            if (gap < least) {
                least = gap;
                down = upward(nx, ny, nz, along);
            }
        }
        for (int i = 0; i < 3 && least > 0.0; i++) {
            for (int j = 0; j < 3; j++) {
                double ex = r[j];
                double ey = r[3 + j];
                double ez = r[6 + j];
                double nx = i == 0 ? 0 : i == 1 ? ez : -ey;
                double ny = i == 0 ? -ez : i == 1 ? 0 : ex;
                double nz = i == 0 ? ey : i == 1 ? -ex : 0;
                double squared = nx * nx + ny * ny + nz * nz;
                if (squared > 1e-12) {
                    double reach = b0 * Math.abs(nx) + b1 * Math.abs(ny) + b2 * Math.abs(nz)
                            + a0 * Math.abs(nx * r[0] + ny * r[3] + nz * r[6])
                            + a1 * Math.abs(nx * r[1] + ny * r[4] + nz * r[7])
                            + a2 * Math.abs(nx * r[2] + ny * r[5] + nz * r[8]);
                    double along = x * nx + y * ny + z * nz;
                    double gap = (reach - Math.abs(along)) / Math.sqrt(squared);
                    if (gap < least) {
                        least = gap;
                        down = upward(nx, ny, nz, along);
                    }
                }
            }
        }
        return new Contact(least, down);
    }

    private static boolean upward(double x, double y, double z, double along) {
        return along != 0 && Giving.down(x, along > 0 ? y : -y, z);
    }
}
