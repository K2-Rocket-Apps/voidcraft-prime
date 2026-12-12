package dev.voidcraft.domain.drone;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Arrays;
import java.util.List;

/** Exact translated upright-cylinder sweep against axis-aligned block shapes in the carrier's model frame. */
public final class DroneCollision {
    private static final double EPSILON = 1e-9;

    private DroneCollision() {
    }

    /** Tangent contact does not count as penetration; every point of a diagonal segment is considered. */
    public static boolean sweep(ModelPoint from, ModelPoint to, DroneAirframeBounds body, BlockCell cell,
            List<BlockCollisionBox> shapes) {
        for (BlockCollisionBox box : shapes) {
            if (intersects(from, to, body, cell.x() + box.minX(), cell.y() + box.minY(),
                    cell.z() + box.minZ(), cell.x() + box.maxX(), cell.y() + box.maxY(),
                    cell.z() + box.maxZ())) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersects(ModelPoint from, ModelPoint to, DroneAirframeBounds body,
            double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double dy = to.y() - from.y();
        double low = minY - body.above() + EPSILON, high = maxY + body.below() - EPSILON;
        double begin = 0, end = 1;
        if (Math.abs(dy) < EPSILON) {
            if (from.y() < low || from.y() > high) {
                return false;
            }
        } else {
            double a = (low - from.y()) / dy, b = (high - from.y()) / dy;
            begin = Math.max(0, Math.min(a, b));
            end = Math.min(1, Math.max(a, b));
            if (begin > end) {
                return false;
            }
        }
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        // Squared distance to a rectangle is a convex piecewise quadratic. Its pieces change only where
        // the centre crosses one of the four edges; evaluate their ends and their stationary point.
        double[] cuts = new double[6];
        cuts[0] = begin;
        cuts[1] = end;
        int count = 2;
        count = cut(cuts, count, from.x(), dx, minX, begin, end);
        count = cut(cuts, count, from.x(), dx, maxX, begin, end);
        count = cut(cuts, count, from.z(), dz, minZ, begin, end);
        count = cut(cuts, count, from.z(), dz, maxZ, begin, end);
        Arrays.sort(cuts, 0, count);
        double threshold = body.radius() * body.radius() - EPSILON;
        for (int i = 0; i < count; i++) {
            if (distance(from, dx, dz, cuts[i], minX, maxX, minZ, maxZ) < threshold) {
                return true;
            }
            if (i + 1 == count) {
                continue;
            }
            double mid = (cuts[i] + cuts[i + 1]) * .5;
            double x = from.x() + dx * mid, z = from.z() + dz * mid;
            double ax = x < minX ? from.x() - minX : x > maxX ? from.x() - maxX : 0;
            double az = z < minZ ? from.z() - minZ : z > maxZ ? from.z() - maxZ : 0;
            double vx = x < minX || x > maxX ? dx : 0;
            double vz = z < minZ || z > maxZ ? dz : 0;
            double square = vx * vx + vz * vz;
            if (square > EPSILON) {
                double t = Math.max(cuts[i], Math.min(cuts[i + 1], -(ax * vx + az * vz) / square));
                if (distance(from, dx, dz, t, minX, maxX, minZ, maxZ) < threshold) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int cut(double[] cuts, int count, double start, double delta, double boundary,
            double begin, double end) {
        if (Math.abs(delta) > EPSILON) {
            double t = (boundary - start) / delta;
            if (t > begin && t < end) {
                cuts[count++] = t;
            }
        }
        return count;
    }

    private static double distance(ModelPoint from, double dx, double dz, double t,
            double minX, double maxX, double minZ, double maxZ) {
        double x = from.x() + dx * t, z = from.z() + dz * t;
        double gx = Math.max(0, Math.max(minX - x, x - maxX));
        double gz = Math.max(0, Math.max(minZ - z, z - maxZ));
        return gx * gx + gz * gz;
    }
}
