package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/** First contact of two rigid, occupied boxes over one physics step. */
final class CollisionSweep {
    static final double MAX_STEP_ROTATION = 0.12;
    static final double EPSILON = 1.0e-7;
    /** The most any point of a cell may move by rotation in a step for the step to be swept as a translation, m. */
    static final double TRANSLATION_TOLERANCE = 1.0e-3;
    private static final double AXIS_EPSILON = 1.0e-12;
    private static final int MAX_ADVANCES = 48;
    private static final ModelVector X = new ModelVector(1, 0, 0);
    private static final ModelVector Y = new ModelVector(0, 1, 0);
    private static final ModelVector Z = new ModelVector(0, 0, 1);

    enum Status { HIT, MISS, OVERLAP, TOUCHING, UNSUPPORTED }

    /** Translation gives an exact exit. Rotating sweeps bound exit using the maximum remaining angular travel. */
    record Result(Status status, double fraction, WorldPoint point, WorldVector normal, double separation,
            double exitBound) {
        static Result of(Status status) {
            return new Result(status, 0, null, null, 0, 0);
        }
    }

    /** Free motion inferred at the start of the step. Rotation is about the physical centre of mass. */
    record Motion(ShipFrame start, ModelPoint pivot, WorldVector travel, WorldVector spin) {
        Motion {
            Objects.requireNonNull(start);
            Objects.requireNonNull(pivot);
            Objects.requireNonNull(travel);
            Objects.requireNonNull(spin);
        }

        ShipFrame frame(double fraction) {
            if (fraction == 0) {
                return start;
            }
            WorldPoint centre = start.toWorld(pivot).plus(travel.scaled(fraction));
            double angle = spin.length() * fraction;
            Rotation before = start.rotation();
            Rotation rotation = before;
            if (angle != 0) {
                Rotation delta = Rotation.ofAxisAngle(spin.x(), spin.y(), spin.z(), angle);
                rotation = compose(delta, before);
            }
            WorldPoint anchor = centre.plus(rotation.rotate(start.modelAnchor().minus(pivot)));
            return new ShipFrame(start.dimension(), start.modelAnchor(), anchor, rotation, 1);
        }

        WorldAabb bounds(BlockRegion region) {
            return bounds(region, 0, 1);
        }

        private WorldAabb bounds(BlockRegion region, double from, double to) {
            Box startBox = box(frame(from), region);
            double pad = spin.length() * radius(startBox, frame(from).toWorld(pivot)) * (to - from);
            WorldVector displacement = travel.scaled(to - from);
            double x = startBox.radius(new WorldVector(1, 0, 0)) + pad + EPSILON;
            double y = startBox.radius(new WorldVector(0, 1, 0)) + pad + EPSILON;
            double z = startBox.radius(new WorldVector(0, 0, 1)) + pad + EPSILON;
            WorldPoint c = startBox.centre;
            return new WorldAabb(start.dimension(),
                    new WorldPoint(c.x() - x + Math.min(0, displacement.x()),
                            c.y() - y + Math.min(0, displacement.y()), c.z() - z + Math.min(0, displacement.z())),
                    new WorldPoint(c.x() + x + Math.max(0, displacement.x()),
                            c.y() + y + Math.max(0, displacement.y()), c.z() + z + Math.max(0, displacement.z())));
        }

        private static Rotation compose(Rotation a, Rotation b) {
            return Rotation.normalized(
                    a.w() * b.x() + a.x() * b.w() + a.y() * b.z() - a.z() * b.y(),
                    a.w() * b.y() - a.x() * b.z() + a.y() * b.w() + a.z() * b.x(),
                    a.w() * b.z() + a.x() * b.y() - a.y() * b.x() + a.z() * b.w(),
                    a.w() * b.w() - a.x() * b.x() - a.y() * b.y() - a.z() * b.z());
        }
    }

    private record Box(WorldPoint centre, WorldVector[] axes, double[] half) {
        double radius(WorldVector axis) {
            return half[0] * Math.abs(axis.dot(axes[0]))
                    + half[1] * Math.abs(axis.dot(axes[1])) + half[2] * Math.abs(axis.dot(axes[2]));
        }

        WorldVector corner(int index) {
            return axes[0].scaled((index & 1) == 0 ? -half[0] : half[0])
                    .plus(axes[1].scaled((index & 2) == 0 ? -half[1] : half[1]))
                    .plus(axes[2].scaled((index & 4) == 0 ? -half[2] : half[2]));
        }
    }

    private record Separation(double gap, WorldVector normal) { }

    private CollisionSweep() { }

    /** Cells on the same two rigid bodies share their initial axes. Never reuse them after rotation. */
    static final class CellPair {
        private final Motion a;
        private final Motion b;
        private final WorldVector[] axesA;
        private final WorldVector[] axesB;
        private final WorldVector[] initialAxes;

        CellPair(Motion a, Motion b) {
            this.a = a;
            this.b = b;
            axesA = basis(a.start);
            axesB = basis(b.start);
            initialAxes = axes(axesA, axesB);
        }

        Result first(BlockCell left, BlockCell right) {
            if (!supported(a, b)) {
                return Result.of(Status.UNSUPPORTED);
            }
            var boxA = new Box(a.start.toWorld(left.centreInModel()), axesA, UNIT_HALF);
            var boxB = new Box(b.start.toWorld(right.centreInModel()), axesB, UNIT_HALF);
            return sweep(a, BlockRegion.of(left), boxA, b, BlockRegion.of(right), boxB, initialAxes);
        }
    }

    private static boolean supported(Motion a, Motion b) {
        return a.start.dimension().equals(b.start.dimension())
                && a.spin.length() <= MAX_STEP_ROTATION && b.spin.length() <= MAX_STEP_ROTATION;
    }

    static Result first(Motion a, BlockRegion regionA, Motion b, BlockRegion regionB) {
        if (!supported(a, b)) {
            return Result.of(Status.UNSUPPORTED);
        }
        Box boxA = box(a.start, regionA);
        Box boxB = box(b.start, regionB);
        return sweep(a, regionA, boxA, b, regionB, boxB, axes(boxA.axes, boxB.axes));
    }

    private static Result sweep(Motion a, BlockRegion regionA, Box boxA, Motion b, BlockRegion regionB,
            Box boxB, WorldVector[] initialAxes) {
        WorldVector relativeTravel = a.travel.minus(b.travel);
        if (a.spin.length() == 0 && b.spin.length() == 0) {
            return translate(boxA, boxB, a.travel, b.travel, relativeTravel, initialAxes);
        }
        double angularTravel = a.spin.length() * radius(boxA, a.start.toWorld(a.pivot))
                + b.spin.length() * radius(boxB, b.start.toWorld(b.pivot));
        if (angularTravel <= TRANSLATION_TOLERANCE) {
            // Issue #651: a falling hull keeps a hair of spin, which moves its farthest cell by micrometres. Swept
            // exactly as a translation, its contact cannot exhaust the advances or clip to nothing (the live Strake
            // drop was refused SWEEP_UNRESOLVED at 42 m/s this way).
            return translate(boxA, boxB, a.travel, b.travel, relativeTravel, initialAxes);
        }
        double fraction = 0;
        for (int step = 0; step < MAX_ADVANCES; step++) {
            if (step != 0) {
                boxA = box(a.frame(fraction), regionA);
                boxB = box(b.frame(fraction), regionB);
            }
            WorldVector[] currentAxes = step == 0 ? initialAxes : axes(boxA.axes, boxB.axes);
            Separation separation = separation(boxA, boxB, currentAxes);
            if (separation.gap <= EPSILON) {
                if (step == 0 && separation.gap < -EPSILON) {
                    return new Result(Status.OVERLAP, 0, null, separation.normal, separation.gap, 0);
                }
                double until = exitBound(boxA, boxB, currentAxes, relativeTravel, angularTravel, fraction);
                Result contact = contact(boxA, boxB, fraction, separation.normal, until);
                if (step == 0 && contact.status == Status.HIT) {
                    WorldVector atA = contact.point.minus(a.start.toWorld(a.pivot));
                    WorldVector atB = contact.point.minus(b.start.toWorld(b.pivot));
                    WorldVector pointTravel = relativeTravel.plus(a.spin.cross(atA)).minus(b.spin.cross(atB));
                    if (pointTravel.dot(contact.normal) >= -EPSILON) {
                        return Result.of(Status.TOUCHING);
                    }
                }
                return contact;
            }
            // A distant keel cell can move centimetres vertically while missing the next floor cell
            // sideways by micrometres. Charging the full rotation against that gap stalls advancement.
            WorldVector n = separation.normal;
            double maxApproach = approach(a, boxA, fraction, negate(n)) + approach(b, boxB, fraction, n)
                    - relativeTravel.dot(n);
            if (maxApproach <= 0) {
                return Result.of(Status.MISS);
            }
            fraction += separation.gap / maxApproach;
            if (fraction > 1) {
                return Result.of(Status.MISS);
            }
        }
        return Result.of(Status.UNSUPPORTED);
    }

    /** On any fixed axis, rotational point motion can oppose translation by at most the sum of both arcs. */
    private static double exitBound(Box a, Box b, WorldVector[] axes, WorldVector relative,
            double angularTravel, double fraction) {
        double until = 1;
        WorldVector delta = a.centre.minus(b.centre);
        for (var axis : axes) {
            if (axis == null) { continue; }
            double speed = relative.dot(axis);
            double minimum = Math.abs(speed) - angularTravel;
            if (minimum <= AXIS_EPSILON) { continue; }
            // Once the trailing support has crossed, even the fastest rotating corner cannot return.
            double remaining = a.radius(axis) + b.radius(axis) - Math.signum(speed) * delta.dot(axis);
            until = Math.min(until, fraction + Math.max(0, remaining + EPSILON) / minimum);
        }
        return until;
    }

    private static Result translate(Box a, Box b, WorldVector travelA, WorldVector travelB,
            WorldVector relative, WorldVector[] initialAxes) {
        WorldVector delta = a.centre.minus(b.centre);
        double enter = Double.NEGATIVE_INFINITY;
        double exit = Double.POSITIVE_INFINITY;
        WorldVector normal = null;
        boolean continuouslyTangent = false;
        Separation starts = separation(a, b, initialAxes);
        if (starts.gap < -EPSILON) {
            return new Result(Status.OVERLAP, 0, null, starts.normal, starts.gap, 0);
        }
        for (WorldVector axis : initialAxes) {
            if (axis == null) {
                continue;
            }
            double position = delta.dot(axis);
            double speed = relative.dot(axis);
            double extent = a.radius(axis) + b.radius(axis);
            if (Math.abs(speed) <= AXIS_EPSILON) {
                if (Math.abs(position) > extent + EPSILON) {
                    return Result.of(Status.MISS);
                }
                continuouslyTangent |= Math.abs(position) >= extent - EPSILON;
                continue;
            }
            double start = (-extent - position) / speed;
            double end = (extent - position) / speed;
            if (Math.min(start, end) > enter) {
                enter = Math.min(start, end);
                normal = speed > 0 ? negate(axis) : axis;
            }
            exit = Math.min(exit, Math.max(start, end));
        }
        if (enter > exit + AXIS_EPSILON || enter > 1 || exit < -AXIS_EPSILON) {
            return Result.of(Status.MISS);
        }
        if (continuouslyTangent || normal == null || enter < -AXIS_EPSILON
                || exit - Math.max(0, enter) <= AXIS_EPSILON) {
            return Result.of(starts.gap <= EPSILON ? Status.TOUCHING : Status.MISS);
        }
        double fraction = Math.max(0, enter);
        return contact(new Box(a.centre.plus(travelA.scaled(fraction)), a.axes, a.half),
                new Box(b.centre.plus(travelB.scaled(fraction)), b.axes, b.half), fraction, normal, Math.min(1, exit));
    }

    private static WorldVector negate(WorldVector vector) {
        return new WorldVector(0.0 - vector.x(), 0.0 - vector.y(), 0.0 - vector.z());
    }

    private static final double[] UNIT_HALF = {0.5, 0.5, 0.5};
    private static final double UNIT_RADIUS = Math.hypot(Math.hypot(0.5, 0.5), 0.5);

    private static WorldVector[] basis(ShipFrame frame) {
        return new WorldVector[] {frame.toWorld(X), frame.toWorld(Y), frame.toWorld(Z)};
    }

    private static Box box(ShipFrame frame, BlockRegion region) {
        double[] half = region.min().equals(region.max()) ? UNIT_HALF : new double[] {
            ((double) region.max().x() - region.min().x() + 1) / 2,
            ((double) region.max().y() - region.min().y() + 1) / 2,
            ((double) region.max().z() - region.min().z() + 1) / 2
        };
        ModelPoint centre = region.min().cornerInModel().plus(new ModelVector(half[0], half[1], half[2]));
        return new Box(frame.toWorld(centre), basis(frame), half);
    }

    private static double radius(Box box, WorldPoint pivot) {
        double diagonal = box.half == UNIT_HALF ? UNIT_RADIUS
                : Math.hypot(Math.hypot(box.half[0], box.half[1]), box.half[2]);
        return box.centre.minus(pivot).length() + diagonal;
    }

    private static WorldVector[] axes(WorldVector[] a, WorldVector[] b) {
        WorldVector[] axes = new WorldVector[15];
        System.arraycopy(a, 0, axes, 0, 3);
        System.arraycopy(b, 0, axes, 3, 3);
        int index = 6;
        for (WorldVector axisA : a) {
            for (WorldVector axisB : b) {
                WorldVector cross = axisA.cross(axisB);
                double length = cross.length();
                axes[index++] = length <= AXIS_EPSILON ? null : cross.scaled(1 / length);
            }
        }
        return axes;
    }

    private static Separation separation(Box a, Box b, WorldVector[] directions) {
        WorldVector delta = a.centre.minus(b.centre);
        double gap = Double.NEGATIVE_INFINITY;
        WorldVector normal = null;
        for (WorldVector axis : directions) {
            if (axis == null) {
                continue;
            }
            double projection = delta.dot(axis);
            double distance = Math.abs(projection) - a.radius(axis) - b.radius(axis);
            if (distance > gap) {
                gap = distance;
                normal = projection < 0 ? negate(axis) : axis;
            }
        }
        return new Separation(gap, normal);
    }

    /** Upper bound on rotational speed towards a fixed axis for the rest of this step. */
    private static double approach(Motion motion, Box box, double fraction, WorldVector axis) {
        double angle = motion.spin.length();
        if (angle == 0) {
            return 0;
        }
        WorldPoint pivot = motion.start.toWorld(motion.pivot).plus(motion.travel.scaled(fraction));
        // axis · (spin × r) = (axis × spin) · r. Maximise that linear form over this box,
        // then bound how far any r can turn before the end of the step by its arc length.
        WorldVector gradient = axis.cross(motion.spin);
        return gradient.dot(box.centre.minus(pivot)) + box.radius(gradient)
                + gradient.length() * radius(box, pivot) * angle * (1 - fraction);
    }

    private static Result contact(Box a, Box b, double fraction, WorldVector normal, double exitBound) {
        // At first contact the clipped edges span the actual contact polygon (or edge/point).
        // Work relative to A's centre to retain precision at the world border.
        Intersection points = new Intersection();
        clipEdges(a, b, a.centre, points);
        clipEdges(b, a, a.centre, points);
        if (points.count == 0) {
            return Result.of(Status.UNSUPPORTED);
        }
        WorldVector offset = points.sum.scaled(1.0 / points.count);
        double plane = (b.centre.minus(a.centre).dot(normal) + b.radius(normal) - a.radius(normal)) / 2;
        WorldPoint point = a.centre.plus(offset.plus(normal.scaled(plane - offset.dot(normal))));
        double gap = a.centre.minus(b.centre).dot(normal) - a.radius(normal) - b.radius(normal);
        return new Result(Status.HIT, fraction, point, normal, gap, exitBound);
    }

    private static final class Intersection {
        private WorldVector sum = WorldVector.ZERO;
        private int count;

        void add(WorldVector point) {
            sum = sum.plus(point);
            count++;
        }
    }

    private static void clipEdges(Box source, Box target, WorldPoint origin, Intersection points) {
        WorldVector sourceOffset = source.centre.minus(origin);
        WorldVector targetOffset = target.centre.minus(origin);
        for (int corner = 0; corner < 8; corner++) {
            WorldVector start = sourceOffset.plus(source.corner(corner));
            for (int axis = 0; axis < 3; axis++) {
                if ((corner & (1 << axis)) == 0) {
                    clipEdge(start, source.axes[axis].scaled(2 * source.half[axis]), targetOffset, target, points);
                }
            }
        }
    }

    private static void clipEdge(WorldVector start, WorldVector edge, WorldVector centre,
            Box box, Intersection points) {
        WorldVector offset = start.minus(centre);
        double enter = 0;
        double exit = 1;
        for (int axis = 0; axis < 3; axis++) {
            double position = offset.dot(box.axes[axis]);
            double speed = edge.dot(box.axes[axis]);
            double limit = box.half[axis] + EPSILON * 2;
            if (Math.abs(speed) <= AXIS_EPSILON) {
                if (Math.abs(position) > limit) {
                    return;
                }
            } else {
                double lo = (-limit - position) / speed;
                double hi = (limit - position) / speed;
                enter = Math.max(enter, Math.min(lo, hi));
                exit = Math.min(exit, Math.max(lo, hi));
                if (enter > exit) {
                    return;
                }
            }
        }
        points.add(start.plus(edge.scaled((enter + exit) / 2)));
    }
}
