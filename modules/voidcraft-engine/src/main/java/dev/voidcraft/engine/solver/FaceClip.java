package dev.voidcraft.engine.solver;

/**
 * The part of one face of a block that lies inside another block. The face is cut by the six planes of the other
 * block, one after the other. The result is a flat patch with an area and a middle, in the other block's axes.
 */
final class FaceClip {

    private double[] points = new double[3 * 16];
    private double[] next = new double[3 * 16];
    private int count;
    double area;
    double x;
    double y;
    double z;

    void start() {
        count = 0;
    }

    void corner(double px, double py, double pz) {
        points[3 * count] = px;
        points[3 * count + 1] = py;
        points[3 * count + 2] = pz;
        count++;
    }

    /** Cuts the face to a box. Returns false when nothing is left. */
    boolean cut(double[] low, double[] high) {
        return cut(low, high, -1, null);
    }

    /** On the swept axis the two limits widen by the given linear function of position. */
    boolean cut(double[] low, double[] high, int swept, double[] slope) {
        for (int axis = 0; axis < 3; axis++) {
            cut(axis, 1.0, low[axis], axis == swept ? slope : null);
            cut(axis, -1.0, -high[axis], axis == swept ? slope : null);
            if (count < 3) {
                return false;
            }
        }
        return measure();
    }

    /** Keeps what has sign * coordinate above a limit. */
    private void cut(int axis, double sign, double limit, double[] slope) {
        int kept = 0;
        for (int from = count - 1, to = 0; to < count; from = to++) {
            double a = sign * points[3 * from + axis] - limit;
            double b = sign * points[3 * to + axis] - limit;
            if (slope != null) {
                a += offset(slope, from);
                b += offset(slope, to);
            }
            if (a > 0.0 != b > 0.0) {
                double share = a / (a - b);
                for (int k = 0; k < 3; k++) {
                    next[3 * kept + k] = points[3 * from + k] + share * (points[3 * to + k] - points[3 * from + k]);
                }
                kept++;
            }
            if (b > 0.0) {
                System.arraycopy(points, 3 * to, next, 3 * kept, 3);
                kept++;
            }
        }
        double[] old = points;
        points = next;
        next = old;
        count = kept;
    }

    private double offset(double[] slope, int at) {
        return slope[0] * points[3 * at] + slope[1] * points[3 * at + 1] + slope[2] * points[3 * at + 2];
    }

    private boolean measure() {
        double sx = 0.0;
        double sy = 0.0;
        double sz = 0.0;
        double sum = 0.0;
        double ox = points[0];
        double oy = points[1];
        double oz = points[2];
        for (int at = 1; at + 1 < count; at++) {
            double ux = points[3 * at] - ox;
            double uy = points[3 * at + 1] - oy;
            double uz = points[3 * at + 2] - oz;
            double vx = points[3 * at + 3] - ox;
            double vy = points[3 * at + 4] - oy;
            double vz = points[3 * at + 5] - oz;
            double nx = uy * vz - uz * vy;
            double ny = uz * vx - ux * vz;
            double nz = ux * vy - uy * vx;
            double size = 0.5 * Math.sqrt(nx * nx + ny * ny + nz * nz);
            sum += size;
            sx += size * (ox + (ux + vx) / 3.0);
            sy += size * (oy + (uy + vy) / 3.0);
            sz += size * (oz + (uz + vz) / 3.0);
        }
        area = sum;
        if (!(sum > 1e-9)) {
            return false;
        }
        x = sx / sum;
        y = sy / sum;
        z = sz / sum;
        return true;
    }

    /** The lowest place of the patch along an axis. */
    double least(int axis) {
        double least = points[axis];
        for (int at = 1; at < count; at++) {
            least = Math.min(least, points[3 * at + axis]);
        }
        return least;
    }

    /** The highest place of the patch along an axis. */
    double most(int axis) {
        double most = points[axis];
        for (int at = 1; at < count; at++) {
            most = Math.max(most, points[3 * at + axis]);
        }
        return most;
    }
}
