package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** All deck transforms use the fixed pivot. Render interpolation never changes the physics sample. */
record ClientDeck(HullPose tick, HullPose drawn, CellBox extent) {
    static Vector3d pivot() {
        var p = ShipBand.PIVOT;
        return new Vector3d(p.x(), p.y(), p.z());
    }

    static Quaterniond rotation(HullPose pose) {
        return new Quaterniond(pose.qx(), pose.qy(), pose.qz(), pose.qw());
    }

    static Matrix4d matrix(HullPose pose) {
        var p = ShipBand.PIVOT;
        return new Matrix4d().translation(pose.px(), pose.py(), pose.pz()).rotate(rotation(pose))
                .translate(-p.x(), -p.y(), -p.z());
    }

    Vector3d velocity(double x, double y, double z) {
        return new Vector3d(tick.wx(), tick.wy(), tick.wz()).cross(x - tick.px(), y - tick.py(), z - tick.pz())
                .add(tick.vx(), tick.vy(), tick.vz());
    }

    AABB bounds() {
        return new AABB(extent.minX(), extent.minY(), extent.minZ(),
                extent.maxX() + 1.0, extent.maxY() + 1.0, extent.maxZ() + 1.0);
    }

    double distanceSquared(double x, double y, double z) {
        var local = drawn.toShip(new WorldPoint(x, y, z));
        double dx = outside(local.x(), extent.minX(), extent.maxX() + 1.0);
        double dy = outside(local.y(), extent.minY(), extent.maxY() + 1.0);
        double dz = outside(local.z(), extent.minZ(), extent.maxZ() + 1.0);
        return dx * dx + dy * dy + dz * dz;
    }

    /** The inverse-rotated envelope bounds the cell search only. Test each shape on all separating axes. */
    Optional<WorldPoint> touch(ClientLevel level, AABB query) {
        var c = query.getCenter();
        var local = tick.toShip(new WorldPoint(c.x, c.y, c.z));
        var centre = new Vector3d(local.x(), local.y(), local.z());
        var inverse = rotation(tick).conjugate();
        Vector3d[] axes = {inverse.transform(new Vector3d(1, 0, 0)), inverse.transform(new Vector3d(0, 1, 0)),
                inverse.transform(new Vector3d(0, 0, 1))};
        var half = new Vector3d(query.getXsize(), query.getYsize(), query.getZsize()).mul(0.5);
        var span = new Vector3d();
        for (int i = 0; i < 3; i++) {
            span.fma(half.get(i), new Vector3d(axes[i]).absolute());
        }
        var search = new AABB(centre.x - span.x, centre.y - span.y, centre.z - span.z,
                centre.x + span.x, centre.y + span.y, centre.z + span.z).inflate(1.0);
        if (!search.intersects(bounds())) {
            return Optional.empty();
        }
        var clipped = search.intersect(bounds());
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(clipped.minX, clipped.minY, clipped.minZ),
                BlockPos.containing(Math.nextDown(clipped.maxX), Math.nextDown(clipped.maxY),
                        Math.nextDown(clipped.maxZ)))) {
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                continue;
            }
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            for (var part : shape.toAabbs()) {
                var block = part.move(pos);
                if (overlap(block, centre, half, axes)) {
                    var spot = witness(block, centre, half, axes);
                    if (spot.isPresent()) {
                        return spot.map(tick::toWorld);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** A witness must belong to both boxes. The closest point to the probe centre may miss a thin probe. */
    static Optional<ModelPoint> witness(AABB block, Vector3d centre, Vector3d half, Vector3d[] axes) {
        var closest = new Vector3d(clamp(centre.x, block.minX, block.maxX), clamp(centre.y, block.minY, block.maxY),
                clamp(centre.z, block.minZ, block.maxZ));
        var delta = new Vector3d(closest).sub(centre);
        if (Math.abs(delta.dot(axes[0])) <= half.x && Math.abs(delta.dot(axes[1])) <= half.y
                && Math.abs(delta.dot(axes[2])) <= half.z) {
            return Optional.of(new ModelPoint(closest.x, closest.y, closest.z));
        }
        // Every intersection vertex is a contained corner or an edge crossing the other box's face.
        var c = block.getCenter();
        var middle = new Vector3d(c.x, c.y, c.z);
        var size = new Vector3d(block.getXsize(), block.getYsize(), block.getZsize()).mul(0.5);
        Vector3d[] unit = {new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1)};
        var hit = clipEdges(middle, size, unit, centre, half, axes);
        return hit.isPresent() ? hit : clipEdges(centre, half, axes, middle, size, unit);
    }

    private static Optional<ModelPoint> clipEdges(Vector3d from, Vector3d size, Vector3d[] frame,
            Vector3d other, Vector3d half, Vector3d[] axes) {
        var start = new Vector3d();
        var relative = new Vector3d();
        for (int i = 0; i < 3; i++) {
            int u = (i + 1) % 3;
            int v = (i + 2) % 3;
            for (int corner = 0; corner < 4; corner++) {
                start.set(from).fma((corner & 1) == 0 ? -size.get(u) : size.get(u), frame[u])
                        .fma((corner & 2) == 0 ? -size.get(v) : size.get(v), frame[v]);
                relative.set(start).sub(other);
                double lo = -size.get(i);
                double hi = size.get(i);
                for (int j = 0; j < 3 && lo <= hi; j++) {
                    double origin = relative.dot(axes[j]);
                    double rate = frame[i].dot(axes[j]);
                    if (rate == 0) {
                        if (Math.abs(origin) > half.get(j)) {
                            lo = Double.POSITIVE_INFINITY;
                        }
                    } else {
                        double a = (-half.get(j) - origin) / rate;
                        double b = (half.get(j) - origin) / rate;
                        lo = Math.max(lo, Math.min(a, b));
                        hi = Math.min(hi, Math.max(a, b));
                    }
                }
                if (lo <= hi) {
                    start.fma((lo + hi) * 0.5, frame[i]);
                    return Optional.of(new ModelPoint(start.x, start.y, start.z));
                }
            }
        }
        return Optional.empty();
    }

    static boolean overlap(AABB block, Vector3d centre, Vector3d half, Vector3d[] axes) {
        var c = block.getCenter();
        var delta = new Vector3d(centre).sub(c.x, c.y, c.z);
        var size = new Vector3d(block.getXsize(), block.getYsize(), block.getZsize()).mul(0.5);
        var cross = new Vector3d();
        for (int i = 0; i < 3; i++) {
            var unit = new Vector3d().setComponent(i, 1);
            if (apart(unit, delta, size, half, axes) || apart(axes[i], delta, size, half, axes)) {
                return false;
            }
            for (var axis : axes) {
                if (apart(unit.cross(axis, cross), delta, size, half, axes)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean apart(Vector3d n, Vector3d delta, Vector3d size, Vector3d half, Vector3d[] axes) {
        double a = Math.abs(n.x) * size.x + Math.abs(n.y) * size.y + Math.abs(n.z) * size.z;
        double b = Math.abs(n.dot(axes[0])) * half.x + Math.abs(n.dot(axes[1])) * half.y
                + Math.abs(n.dot(axes[2])) * half.z;
        return Math.abs(delta.dot(n)) > a + b;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(value, max));
    }

    private static double outside(double value, double min, double max) {
        return Math.max(0.0, Math.max(min - value, value - max));
    }
}
