package dev.voidcraft.adapter.fabric.client.camera;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Client camera geometry for #518. All sweep fractions refer to the original world-space segment. */
public final class CameraCollisionGeometry {

    // A moving piston can carry a wall's existing 0.5 m overhang a further full cell outside its storage cell.
    private static final double VISUAL_OVERHANG = 1.5;

    private CameraCollisionGeometry() {
    }

    /** A sphere enclosing every corner of this frame's actual near plane, plus 2 cm of separation. */
    public static double nearPlaneRadius(Matrix4fc projection) {
        Matrix4f inverse = new Matrix4f(projection).invert();
        double radius = 0.1;
        for (int x = -1; x <= 1; x += 2) {
            for (int y = -1; y <= 1; y += 2) {
                Vector3f corner = inverse.transformProject(new Vector3f(x, y, -1));
                radius = Math.max(radius, corner.length());
            }
        }
        return radius + 0.02;
    }

    /**
     * The point along the centre-to-eye ray just outside the carrying hull's expanded model bound.
     * It can exceed one when the original eye was itself inside that bound.
     */
    public static double exteriorFraction(Vec3 centre, Vec3 eye, double radius, Matrix4dc modelToWorld,
            AABB modelBounds) {
        Matrix4d inverse = new Matrix4d(modelToWorld).invert();
        Vec3 from = point(inverse, centre);
        Vec3 to = point(inverse, eye);
        Vec3 padding = modelRadius(inverse, radius);
        double exit = boundary(modelBounds.inflate(padding.x + VISUAL_OVERHANG,
                padding.y + VISUAL_OVERHANG, padding.z + VISUAL_OVERHANG), from, to,
                true, Double.POSITIVE_INFINITY);
        return exit + 0.01 / centre.distanceTo(eye);
    }

    /**
     * Sweeps a conservative camera volume through actual visual shapes, never treating a ship's bound as solid.
     * The sphere becomes an enclosing model-axis box through the inverse transform, including ship scale.
     * DDA visits only cells along the clipped segment and neighbours reached by that volume.
     *
     * @param modelBounds the ship's exclusive model bound; null for the static world
     * @param shapes shapes at level-stored model/block positions; must not load missing chunks
     * @return first obstructed fraction, one when clear, zero for initial overlap or exhausted work
     */
    public static double sweep(Vec3 worldFrom, Vec3 worldTo, double radius, Matrix4dc modelToWorld,
            AABB modelBounds, Function<BlockPos, VoxelShape> shapes, Budget budget) {
        if (budget.exhausted()) {
            return 0;
        }
        Matrix4d inverse = new Matrix4d(modelToWorld).invert();
        Vec3 from = point(inverse, worldFrom);
        Vec3 to = point(inverse, worldTo);
        Vec3 padding = modelRadius(inverse, radius);
        if (!finite(from) || !finite(to) || !finite(padding) || radius < 0) {
            return 0;
        }
        double entry = 0;
        double exit = 1;
        if (modelBounds != null) {
            AABB expanded = modelBounds.inflate(padding.x + VISUAL_OVERHANG,
                    padding.y + VISUAL_OVERHANG, padding.z + VISUAL_OVERHANG);
            entry = boundary(expanded, from, to, false, 1);
            if (!Double.isFinite(entry)) {
                return 1;
            }
            exit = boundary(expanded, from, to, true, 1);
        }
        Sweep sweep = new Sweep(from, to, padding, shapes, budget);
        Vec3 start = from.lerp(to, Math.max(0, entry - 1e-7));
        Vec3 end = from.lerp(to, Math.min(1, exit + 1e-7));
        if (start.distanceToSqr(end) < 1e-16) {
            sweep.visit(BlockPos.containing(start));
        } else {
            BlockGetter.traverseBlocks(start, end, sweep, (cast, cell) -> cast.visit(cell), cast -> cast.closest);
        }
        return sweep.closest;
    }

    private static Vec3 point(Matrix4dc transform, Vec3 point) {
        Vector3d result = transform.transformPosition(new Vector3d(point.x, point.y, point.z));
        return new Vec3(result.x, result.y, result.z);
    }

    private static Vec3 modelRadius(Matrix4dc inverse, double radius) {
        return new Vec3(radius * Math.sqrt(square(inverse.m00()) + square(inverse.m10()) + square(inverse.m20())),
                radius * Math.sqrt(square(inverse.m01()) + square(inverse.m11()) + square(inverse.m21())),
                radius * Math.sqrt(square(inverse.m02()) + square(inverse.m12()) + square(inverse.m22())));
    }

    private static double square(double value) {
        return value * value;
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    /** Double-precision slab test; unlike AABB.clip it also recognizes an initially embedded camera. */
    private static double boundary(AABB box, Vec3 from, Vec3 to, boolean exit, double limit) {
        double first = 0;
        double last = limit;
        for (int axis = 0; axis < 3; axis++) {
            double start = axis == 0 ? from.x : axis == 1 ? from.y : from.z;
            double delta = (axis == 0 ? to.x : axis == 1 ? to.y : to.z) - start;
            double low = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
            double high = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
            if (Math.abs(delta) < 1e-12) {
                if (start < low || start > high) {
                    return Double.POSITIVE_INFINITY;
                }
            } else {
                double a = (low - start) / delta;
                double b = (high - start) / delta;
                first = Math.max(first, Math.min(a, b));
                last = Math.min(last, Math.max(a, b));
                if (first > last) {
                    return Double.POSITIVE_INFINITY;
                }
            }
        }
        return exit ? last : first;
    }

    /** Shared by world and every ship for one frame; exhaustion conservatively refuses the external eye. */
    public static final class Budget {
        private static final int LIMIT = 262_144;
        private int remaining = LIMIT;

        private boolean spend() {
            if (remaining == 0) {
                return false;
            }
            remaining--;
            return true;
        }

        /** Whether the frame's bounded query work has been consumed. */
        public boolean exhausted() {
            return remaining == 0;
        }
    }

    private static final class Sweep {
        private final Vec3 from;
        private final Vec3 to;
        private final Vec3 padding;
        private final Function<BlockPos, VoxelShape> shapes;
        private final Budget budget;
        private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        private final LongOpenHashSet visited = new LongOpenHashSet();
        private double closest = 1;

        private Sweep(Vec3 from, Vec3 to, Vec3 padding, Function<BlockPos, VoxelShape> shapes, Budget budget) {
            this.from = from;
            this.to = to;
            this.padding = padding;
            this.shapes = shapes;
            this.budget = budget;
        }

        private Double visit(BlockPos cell) {
            if (boundary(new AABB(cell), from, to, false, 1) > closest) {
                return closest;
            }
            int rx = (int) Math.ceil(padding.x + VISUAL_OVERHANG);
            int ry = (int) Math.ceil(padding.y + VISUAL_OVERHANG);
            int rz = (int) Math.ceil(padding.z + VISUAL_OVERHANG);
            // Refuse extreme scales/projections before either integer overflow or an unbounded neighbour loop.
            if ((2.0 * rx + 1) * (2.0 * ry + 1) * (2.0 * rz + 1) > budget.remaining) {
                budget.remaining = 0;
                closest = 0;
                return closest;
            }
            for (int dx = -rx; dx <= rx; dx++) {
                for (int dy = -ry; dy <= ry; dy++) {
                    for (int dz = -rz; dz <= rz; dz++) {
                        if (!budget.spend()) {
                            closest = 0;
                            return closest;
                        }
                        position.set(cell.getX() + dx, cell.getY() + dy, cell.getZ() + dz);
                        if (boundary(new AABB(position).inflate(padding.x + VISUAL_OVERHANG,
                                padding.y + VISUAL_OVERHANG, padding.z + VISUAL_OVERHANG),
                                from, to, false, 1) > closest || !visited.add(position.asLong())) {
                            continue;
                        }
                        for (AABB part : shapes.apply(position).toAabbs()) {
                            double hit = boundary(part.move(position).inflate(padding.x, padding.y, padding.z),
                                    from, to, false, 1);
                            closest = Math.min(closest, hit);
                        }
                    }
                }
            }
            return closest == 0 ? closest : null;
        }
    }
}
