package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Clips one candidate manifold piece to measured hull and intruder geometry. */
public final class ContactFootprint {
    /** A resident collision shape at the measured compression pose, in its own frame. */
    public record Shape(ShipFrame frame, BlockCell cell, BlockCollisionBox box) { }

    private record Point(double u, double v) {
        double cross(Point other) { return u * other.v - v * other.u; }
        double dot(Point other) { return u * other.u + v * other.v; }
        Point lerp(Point other, double fraction) {
            return new Point(Math.fma(other.u - u, fraction, u), Math.fma(other.v - v, fraction, v));
        }
    }

    private ContactFootprint() { }

    /** Keep the full slip along the surface, but probe immediately across the initial normal plane. */
    static WorldPoint alongSurface(ShipFrame first, ShipFrame compressed, ModelPoint plane, WorldVector outward) {
        var travel = compressed.worldAnchor().minus(first.worldAnchor());
        return compressed.toWorld(plane).plus(outward.scaled(1e-6 - travel.dot(outward)));
    }

    /**
     * Sample the first bearing layer during the relative sweep. If the contact plane would
     * leave the opposing box before the end of the step, clip inside its projected interval.
     * The slice must still have positive area and occupied depth in the actual two shapes.
     * The probe changes neither body pose nor the displacement available to the solver.
     */
    static Optional<ContactPatch.Column> entry(ShipFrame first, Shape hull, Shape other,
            ModelPoint plane, ModelVector inward, double fraction, boolean supported) {
        if (supported) { return measure(first, hull, other, plane, inward, fraction, true); }
        return section(first, hull, other, plane, inward)
                .flatMap(cut -> cut.clip(first, other, plane, inward, fraction));
    }

    record Section(Shape hull, double interior) {
        Optional<ContactPatch.Column> clip(ShipFrame first, Shape other, ModelPoint plane, ModelVector inward,
                double fraction) {
            return slice(first, hull, other, plane, inward, fraction, false, interior);
        }
    }

    static Optional<Section> section(ShipFrame first, Shape hull, Shape other, ModelPoint plane, ModelVector inward) {
        var outward = first.toWorld(inward).scaled(-1);
        var travel = hull.frame().worldAnchor().minus(first.worldAnchor());
        double approach = travel.dot(outward);
        if (!(approach > 0)) { return Optional.empty(); }

        var a = interval(hull, plane, inward);
        var b = interval(other, other.frame().toModel(first.toWorld(plane)), other.frame().toModel(outward));
        double touch = a.near + b.near;
        double full = Math.min(a.far + b.near, b.far + a.near);
        if (approach <= touch || full <= 0) { return Optional.empty(); }
        if (approach > full) {
            // At the first full overlap the thinner projection is just covered. A midpoint
            // in time would halve the quoted stroke once travel exceeds one layer.
            var offset = travel.scaled(full / approach);
            var pose = new ShipFrame(first.dimension(), first.modelAnchor(), first.worldAnchor().plus(offset),
                    first.rotation(), first.scale());
            hull = new Shape(pose, hull.cell(), hull.box());
            approach = full;
        }
        // A tilted face can be tangent at the witness. Both hulls must clip the same interior
        // cross-section even when one initial contact is an edge and the other is a broad face.
        double from = Math.max(a.near, approach - b.far);
        double to = Math.min(a.far, approach - b.near);
        if (to <= from) { return Optional.empty(); }
        return Optional.of(new Section(hull, (from + to) / 2));
    }

    private record Interval(double near, double far) { }

    private static Interval interval(Shape shape, ModelPoint plane, ModelVector n) {
        var box = shape.box();
        var centre = shape.cell().cornerInModel().plus(new ModelVector((box.minX() + box.maxX()) / 2,
                (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2));
        double middle = centre.minus(plane).dot(n);
        double half = (Math.abs(n.x()) * (box.maxX() - box.minX())
                + Math.abs(n.y()) * (box.maxY() - box.minY())
                + Math.abs(n.z()) * (box.maxZ() - box.minZ())) / 2;
        return new Interval(middle - half, middle + half);
    }

    /**
     * Measure a positive-area slice on the contact plane, and the length of occupied intruder geometry behind its
     * centroid along the inward normal. The contact plane is target-local, so a moving target can be sampled at
     * its measured compression pose and carried back to the first-contact frame. Terrain uses an unrotated frame.
     * The caller supplies bounded, disjoint candidate pieces after the broad phase.
     */
    public static Optional<ContactPatch.Column> measure(ShipFrame firstContact, Shape hullAtCompression,
            Shape intruderAtCompression, ModelPoint planePoint, ModelVector inward, double firstFraction) {
        return measure(firstContact, hullAtCompression, intruderAtCompression, planePoint, inward,
                firstFraction, false);
    }

    static Optional<ContactPatch.Column> measure(ShipFrame firstContact, Shape hullAtCompression,
            Shape intruderAtCompression, ModelPoint planePoint, ModelVector inward, double firstFraction,
            boolean supportedSlide) {
        return slice(firstContact, hullAtCompression, intruderAtCompression, planePoint, inward, firstFraction,
                supportedSlide, 0);
    }

    private static Optional<ContactPatch.Column> slice(ShipFrame firstContact, Shape hull, Shape intruder,
            ModelPoint planePoint, ModelVector inward, double firstFraction, boolean supportedSlide,
            double interior) {
        if (!firstContact.isUnitScale() || !hull.frame().isUnitScale() || !intruder.frame().isUnitScale()
                || !firstContact.dimension().equals(hull.frame().dimension())
                || !firstContact.dimension().equals(intruder.frame().dimension())
                || Math.abs(inward.length() - 1) > 1e-8) {
            throw new IllegalArgumentException("contact geometry must share a dimension and use rigid frames");
        }
        ModelVector plane = planePoint.minus(hull.cell().cornerInModel());
        if (plane.x() < 0 || plane.x() > 1 || plane.y() < 0 || plane.y() > 1 || plane.z() < 0 || plane.z() > 1) {
            throw new IllegalArgumentException("contact plane must be anchored in the exterior cell");
        }
        if (interior != 0) {
            plane = plane.plus(inward.scaled(interior));
            planePoint = planePoint.plus(inward.scaled(interior));
        }
        ModelVector tangent = Math.abs(inward.x()) < 0.75 ? new ModelVector(1, 0, 0) : new ModelVector(0, 1, 0);
        ModelVector u = inward.cross(tangent);
        u = u.scaled(1 / u.length());
        ModelVector v = inward.cross(u);
        List<Point> polygon = List.of(new Point(-2, -2), new Point(2, -2), new Point(2, 2), new Point(-2, 2));
        polygon = clipBox(polygon, plane, u, v, hull.box());
        polygon = clipBox(polygon, plane, u, v, BlockCollisionBox.FULL_CELL);

        var targetPose = hull.frame();
        var otherPose = intruder.frame();
        var otherPlane = otherPose.toModel(targetPose.toWorld(planePoint)).minus(intruder.cell().cornerInModel());
        var otherU = otherPose.toModel(targetPose.toWorld(u));
        var otherV = otherPose.toModel(targetPose.toWorld(v));
        var otherNormal = otherPose.toModel(targetPose.toWorld(inward));
        polygon = clipBox(polygon, otherPlane, otherU, otherV, intruder.box());
        if (polygon.size() < 3) {
            return Optional.empty();
        }
        double doubledArea = 0;
        double centroidU = 0;
        double centroidV = 0;
        for (int i = 0; i < polygon.size(); i++) {
            Point left = polygon.get(i);
            Point right = polygon.get((i + 1) % polygon.size());
            double cross = left.cross(right);
            doubledArea += cross;
            centroidU += (left.u() + right.u()) * cross;
            centroidV += (left.v() + right.v()) * cross;
        }
        if (doubledArea <= 1e-12) {
            return Optional.empty();
        }
        centroidU /= 3 * doubledArea;
        centroidV /= 3 * doubledArea;
        var centre = planePoint.plus(u.scaled(centroidU)).plus(v.scaled(centroidV));
        var otherCentre = otherPlane.plus(otherU.scaled(centroidU)).plus(otherV.scaled(centroidV));
        var box = intruder.box();
        double depth = Math.min(exit(otherCentre.x(), otherNormal.x(), box.minX(), box.maxX()),
                Math.min(exit(otherCentre.y(), otherNormal.y(), box.minY(), box.maxY()),
                        exit(otherCentre.z(), otherNormal.z(), box.minZ(), box.maxZ())));
        if (interior != 0) {
            // Recover the occupied chord through the polygon centroid. Its entry, rather than
            // the sampling plane, anchors the planner in the material's exterior cell.
            var local = centre.minus(hull.cell().cornerInModel());
            double back = Math.min(distance(local, inward.scaled(-1), hull.box()),
                    distance(otherCentre, otherNormal.scaled(-1), box));
            if (!(back >= 0)) { return Optional.empty(); }
            centre = centre.plus(inward.scaled(-back));
            depth = Math.min(depth, distance(local, inward, hull.box())) + back;
        }
        if (supportedSlide && Math.abs(depth) <= 1e-12) {
            // Shear acts on the exposed material at the common plane. It has no normal penetration.
            // Limit its path to the thickness of this hull shape along the inward normal.
            var surface = hull.box();
            depth = Math.min(exit(plane.x(), inward.x(), surface.minX(), surface.maxX()),
                    Math.min(exit(plane.y(), inward.y(), surface.minY(), surface.maxY()),
                            exit(plane.z(), inward.z(), surface.minZ(), surface.maxZ())));
        }
        if (depth <= 1e-12) {
            return Optional.empty();
        }
        return Optional.of(new ContactPatch.Column(hull.cell(), firstContact.toWorld(centre), doubledArea / 2,
                depth, firstFraction));
    }

    private static List<Point> clipBox(List<Point> polygon, ModelVector origin, ModelVector u, ModelVector v,
            BlockCollisionBox box) {
        polygon = clip(polygon, new Point(u.x(), v.x()), box.maxX() - origin.x());
        polygon = clip(polygon, new Point(-u.x(), -v.x()), origin.x() - box.minX());
        polygon = clip(polygon, new Point(u.y(), v.y()), box.maxY() - origin.y());
        polygon = clip(polygon, new Point(-u.y(), -v.y()), origin.y() - box.minY());
        polygon = clip(polygon, new Point(u.z(), v.z()), box.maxZ() - origin.z());
        return clip(polygon, new Point(-u.z(), -v.z()), origin.z() - box.minZ());
    }

    private static List<Point> clip(List<Point> polygon, Point slope, double bound) {
        if (polygon.isEmpty()) {
            return polygon;
        }
        List<Point> retained = new ArrayList<>(polygon.size() + 1);
        Point previous = polygon.get(polygon.size() - 1);
        double from = bound - previous.dot(slope);
        for (Point point : polygon) {
            double to = bound - point.dot(slope);
            if ((from < 0) != (to < 0)) {
                retained.add(previous.lerp(point, from / (from - to)));
            }
            if (to >= 0) {
                retained.add(point);
            }
            previous = point;
            from = to;
        }
        return retained;
    }

    private static double distance(ModelVector p, ModelVector n, BlockCollisionBox box) {
        return Math.min(exit(p.x(), n.x(), box.minX(), box.maxX()),
                Math.min(exit(p.y(), n.y(), box.minY(), box.maxY()), exit(p.z(), n.z(), box.minZ(), box.maxZ())));
    }

    private static double exit(double position, double direction, double min, double max) {
        if (Math.abs(direction) < 1e-12) {
            return Double.POSITIVE_INFINITY;
        }
        return ((direction > 0 ? max : min) - position) / direction;
    }
}
