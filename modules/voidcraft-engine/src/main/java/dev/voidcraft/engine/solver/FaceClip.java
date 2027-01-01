package dev.voidcraft.engine.solver;

import java.util.Arrays;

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
    /** Centre of the widest polygon, distinct from the mean centre of pressure. */
    double biteX;
    double biteY;
    double biteZ;

    private final double[] face = new double[3 * 16];
    private final double[] widest = new double[3 * 16];
    private final double[] travel = new double[3 * 16];
    private double[] times = new double[34];
    private final double[] tilt = new double[3];
    private final double[] drift = new double[3];
    private final double[][] twist = new double[3][3];
    private double widestTime;
    /** Second moments per square metre, in the two axes of the holder face. */
    double uu;
    double uv;
    double vv;

    void moments(double[] rotation, int u, int v) {
        // Integrate over triangles from the first vertex. One edge's signed area is
        // proportional to the cross product of its ends in the two axes of the face.
        double sum = 0;
        double su = 0;
        double sv = 0;
        double suu = 0;
        double suv = 0;
        double svv = 0;
        double a = 0;
        double b = 0;
        for (int index = 1; index < count; index++) {
            double dx = points[3 * index] - points[0];
            double dy = points[3 * index + 1] - points[1];
            double dz = points[3 * index + 2] - points[2];
            double c = rotation[u] * dx + rotation[u + 3] * dy + rotation[u + 6] * dz;
            double d = rotation[v] * dx + rotation[v + 3] * dy + rotation[v + 6] * dz;
            double weight = a * d - b * c;
            sum += weight;
            su += weight * (a + c);
            sv += weight * (b + d);
            suu += weight * (a * a + a * c + c * c);
            suv += weight * (2 * a * b + a * d + c * b + 2 * c * d);
            svv += weight * (b * b + b * d + d * d);
            a = c;
            b = d;
        }
        double cu = su / (3 * sum);
        double cv = sv / (3 * sum);
        uu = Math.max(0.0, suu / (6 * sum) - cu * cu);
        uv = suv / (12 * sum) - cu * cv;
        vv = Math.max(0.0, svv / (6 * sum) - cv * cv);
    }

    double enters;
    double mean;
    double effective;

    /**
     * Integrates the area and first moments of the face over the time it pushes. Cut the four sides once. The
     * other two planes move with the normal speed of the face, which varies linearly across a turning face.
     * A corner entering or leaving changes the polygon, so start a new interval at each such time.
     */
    boolean sweep(double[] low, double[] high, int axis, double along, double centre, double[] slope) {
        for (int side = 0; side < 3; side++) {
            if (side != axis) {
                cut(side, 1.0, low[side], null);
                cut(side, -1.0, -high[side], null);
                if (count < 3) {
                    return false;
                }
            }
        }
        double from = low[axis];
        double to = high[axis];
        double sign = Math.copySign(1.0, along);
        double least = Double.POSITIVE_INFINITY;
        double most = Double.NEGATIVE_INFINITY;
        int n = 2;
        times[0] = 0;
        times[1] = 1;
        for (int i = 0; i < count; i++) {
            double at = points[3 * i + axis];
            double half = sign * (centre + offset(slope, i));
            least = Math.min(least, at - Math.abs(half));
            most = Math.max(most, at + Math.abs(half));
            if (Math.abs(half) > 1e-12) {
                n = crossing(n, 0.5 + 0.5 * (from - at) / half);
                n = crossing(n, 0.5 + 0.5 * (to - at) / half);
            }
        }
        if (most <= from || least >= to) {
            return false;
        }
        if (least >= from && most <= to) {
            enters = 0.0;
            mean = 0.5;
            boolean hit = measure();
            rememberBite();
            effective = area;
            return hit;
        }
        return integrate(n, low, high, axis, sign, centre, slope);
    }

    /** Half a part of relative motion at the centre of the receiving cell, in its axes.
     * A point p of the driving face moves by drift + spin cross p in that time. */
    void motion(double x, double y, double z, double wx, double wy, double wz) {
        drift[0] = x;
        drift[1] = y;
        drift[2] = z;
        twist[0][1] = -wz;
        twist[0][2] = wy;
        twist[1][0] = wz;
        twist[1][2] = -wx;
        twist[2][0] = -wy;
        twist[2][1] = wx;
    }

    /** A face sliding across a seam can leave one plate before it even reaches the other.
     * Keep all three pairs of clipping planes moving together in material coordinates. */
    boolean moving(double[] low, double[] high, int front, double along, double centre, double[] slope) {
        int n = 2;
        times[0] = 0;
        times[1] = 1;
        for (int axis = 0; axis < 3; axis++) {
            double least = Double.POSITIVE_INFINITY;
            double most = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                double at = points[3 * i + axis];
                double half = drift[axis] + offset(twist[axis], i);
                travel[3 * i + axis] = half;
                least = Math.min(least, at - Math.abs(half));
                most = Math.max(most, at + Math.abs(half));
                if (Math.abs(half) > 1e-12) {
                    n = crossing(n, 0.5 + 0.5 * (low[axis] - at) / half);
                    n = crossing(n, 0.5 + 0.5 * (high[axis] - at) / half);
                }
            }
            if (most <= low[axis] || least >= high[axis]) {
                return false;
            }
        }
        n = edgeTimes(n, low, high);
        // Without a boundary crossing a persistent strip grips at its midpoint width.
        // Charging the widest extrapolated width would give a growing corner unearned grip.
        return n == 2 ? sweep(low, high, front, along, centre, slope)
                : integrate(n, low, high, -1, 1, 0, null);
    }

    /** A moving edge can sweep over a receiving edge without a vertex ever crossing a plane. */
    private int edgeTimes(int n, double[] low, double[] high) {
        for (int start = 3 * (count - 1), end = 0; end < 3 * count; start = end, end += 3) {
            int xSides = sides(start, end, 0, low, high);
            int ySides = sides(start, end, 1, low, high);
            int zSides = sides(start, end, 2, low, high);
            if (xSides != 0 && ySides != 0) {
                n = edgePair(n, start, end, 0, xSides, ySides, low, high);
            }
            if (ySides != 0 && zSides != 0) {
                n = edgePair(n, start, end, 1, ySides, zSides, low, high);
            }
            if (zSides != 0 && xSides != 0) {
                n = edgePair(n, start, end, 2, zSides, xSides, low, high);
            }
        }
        return n;
    }

    private int sides(int start, int end, int axis, double[] low, double[] high) {
        int a = start + axis;
        int b = end + axis;
        double least = Math.min(points[a] - Math.abs(travel[a]), points[b] - Math.abs(travel[b]));
        double most = Math.max(points[a] + Math.abs(travel[a]), points[b] + Math.abs(travel[b]));
        int lower = least < low[axis] && low[axis] < most ? 1 : 0;
        return least < high[axis] && high[axis] < most ? lower | 2 : lower;
    }

    private int edgePair(int n, int start, int end, int u, int us, int vs, double[] low, double[] high) {
        int v = (u + 1) % 3;
        int w = (u + 2) % 3;
        double ax = travel[start + u];
        double ay = travel[start + v];
        double dx = points[end + u] - points[start + u];
        double dy = points[end + v] - points[start + v];
        double vx = travel[end + u] - ax;
        double vy = travel[end + v] - ay;
        double a = ax * vy - ay * vx;
        for (int i = us; i > 0; i &= i - 1) {
            double x = points[start + u] - ((i & 1) != 0 ? low[u] : high[u]);
            for (int j = vs; j > 0; j &= j - 1) {
                double y = points[start + v] - ((j & 1) != 0 ? low[v] : high[v]);
                // At contact the projected endpoints are collinear with the receiving corner.
                // The signed area is quadratic in the centred time s = 2t - 1.
                double b = ax * dy - ay * dx + x * vy - y * vx;
                double c = x * dy - y * dx;
                if (Math.abs(c) > Math.abs(b) + Math.abs(a)) {
                    continue;
                }
                double discriminant = b * b - 4 * a * c;
                if (discriminant < 0) {
                    continue;
                }
                double q = -0.5 * (b + Math.copySign(Math.sqrt(discriminant), b));
                if (Math.abs(q) > Math.abs(c)) {
                    n = meet(n, c / q, x, y, start, end, w, low[w], high[w]);
                }
                if (Math.abs(a) > Math.abs(q)) {
                    n = meet(n, q / a, x, y, start, end, w, low[w], high[w]);
                }
            }
        }
        return n;
    }

    private int meet(int n, double time, double x, double y, int start, int end, int w, double low, double high) {
        int u = (w + 1) % 3;
        int v = (w + 2) % 3;
        double dx = points[end + u] - points[start + u] + time * (travel[end + u] - travel[start + u]);
        double dy = points[end + v] - points[start + v] + time * (travel[end + v] - travel[start + v]);
        double along = Math.abs(dx) >= Math.abs(dy)
                ? -(x + time * travel[start + u]) / dx : -(y + time * travel[start + v]) / dy;
        if (!(along > 0 && along < 1)) {
            return n;
        }
        double from = points[start + w] + time * travel[start + w];
        double to = points[end + w] + time * travel[end + w];
        double at = from + along * (to - from);
        return at >= low && at <= high ? crossing(n, 0.5 + 0.5 * time) : n;
    }

    private boolean integrate(int n, double[] low, double[] high, int axis, double sign, double centre,
            double[] slope) {
        int corners = count;
        System.arraycopy(points, 0, face, 0, 3 * corners);
        Arrays.sort(times, 0, n);
        double sx = 0;
        double sy = 0;
        double sz = 0;
        double time = 0;
        double peak = 0;
        int caught = 0;
        effective = 0;
        enters = 1.0;
        for (int i = 1; i < n; i++) {
            double half = 0.5 * (times[i] - times[i - 1]);
            if (half <= 1e-12) {
                continue;
            }
            // Two Gauss points integrate a translating polygon's cubic first moments exactly.
            double mid = times[i - 1] + half;
            // Neither quadrature point is a vertex crossing. Also measure the actual
            // endpoints for the hook's footprint, without adding any time to the impulse.
            for (int sample = 0; sample < 4; sample++) {
                double t = switch (sample) {
                    case 0 -> times[i - 1];
                    case 1 -> times[i];
                    case 2 -> mid - half / Math.sqrt(3.0);
                    default -> mid + half / Math.sqrt(3.0);
                };
                count = corners;
                System.arraycopy(face, 0, points, 0, 3 * count);
                double scale = sign * (2 * t - 1);
                if (axis >= 0) {
                    slice(axis, low[axis], high[axis], scale, centre, slope);
                } else {
                    for (int side = 0; side < 3 && count >= 3; side++) {
                        slice(side, low[side], high[side], scale, drift[side], twist[side]);
                    }
                }
                if (count < 3 || !measure()) {
                    continue;
                }
                if (area > peak) {
                    peak = area;
                    widestTime = axis >= 0 ? 0 : scale;
                    rememberBite();
                    caught = count;
                    System.arraycopy(points, 0, widest, 0, 3 * count);
                }
                if (sample < 2) {
                    continue;
                }
                enters = Math.min(enters, times[i - 1]);
                double weight = area * half;
                effective += weight;
                sx += weight * x;
                sy += weight * y;
                sz += weight * z;
                time += weight * t;
            }
        }
        if (!(effective > 1e-12)) {
            return false;
        }
        count = caught;
        System.arraycopy(widest, 0, points, 0, 3 * count);
        area = peak;
        x = sx / effective;
        y = sy / effective;
        z = sz / effective;
        mean = time / effective;
        return true;
    }

    private void slice(int axis, double from, double to, double scale, double centre, double[] slope) {
        for (int k = 0; k < 3; k++) {
            tilt[k] = scale * slope[k];
        }
        cut(axis, 1.0, from - scale * centre, tilt);
        for (int k = 0; k < 3; k++) {
            tilt[k] = -tilt[k];
        }
        cut(axis, -1.0, scale * centre - to, tilt);
    }

    private void rememberBite() {
        biteX = x;
        biteY = y;
        biteZ = z;
    }

    private int crossing(int n, double time) {
        if (time > 0.0 && time < 1.0) {
            if (n == times.length) {
                times = Arrays.copyOf(times, 2 * n);
            }
            times[n++] = time;
        }
        return n;
    }

    void start() {
        widestTime = 0;
        count = 0;
    }

    void corner(double px, double py, double pz) {
        points[3 * count] = px;
        points[3 * count + 1] = py;
        points[3 * count + 2] = pz;
        count++;
    }

    /** Include the boundary itself for the instantaneous footprint. Only samples inside
     * a time interval add work, so touching a plane for an instant cannot deliver an impulse. */
    private void cut(int axis, double sign, double limit, double[] slope) {
        int kept = 0;
        for (int from = count - 1, to = 0; to < count; from = to++) {
            double a = sign * points[3 * from + axis] - limit;
            double b = sign * points[3 * to + axis] - limit;
            if (slope != null) {
                a += offset(slope, from);
                b += offset(slope, to);
            }
            if (a > 0 && b < 0 || a < 0 && b > 0) {
                double share = a / (a - b);
                for (int k = 0; k < 3; k++) {
                    next[3 * kept + k] = points[3 * from + k] + share * (points[3 * to + k] - points[3 * from + k]);
                }
                kept++;
            }
            if (b >= 0) {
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
        double least = position(axis, 0);
        for (int at = 1; at < count; at++) {
            least = Math.min(least, position(axis, at));
        }
        return least;
    }

    /** Edge exposure belongs to the receiving cell at contact. Moment arms stay on the driving face. */
    private double position(int axis, int at) {
        double point = points[3 * at + axis];
        return widestTime == 0 ? point : point + widestTime * (drift[axis] + offset(twist[axis], at));
    }

    /** The highest place of the patch along an axis. */
    double most(int axis) {
        double most = position(axis, 0);
        for (int at = 1; at < count; at++) {
            most = Math.max(most, position(axis, at));
        }
        return most;
    }
}
