package dev.voidcraft.adapter.vs.contact;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import org.joml.Vector3d;

/**
 * Keep the symmetric point-mass tensor even though the Classic host exposes a scalar.
 * The measured projection is the mean length of the three tensor columns. Project
 * only after removing the cells and translating to the new centre. The projection
 * is nonlinear, so subtracting independently projected cell moments is incorrect.
 */
final class ClassicInertia {
    private double xx, yy, zz, xy, yz, zx;

    void add(double kg, Vector3d r) {
        xx += kg * (r.y * r.y + r.z * r.z);
        yy += kg * (r.z * r.z + r.x * r.x);
        zz += kg * (r.x * r.x + r.y * r.y);
        xy -= kg * r.x * r.y;
        yz -= kg * r.y * r.z;
        zx -= kg * r.z * r.x;
    }

    private double project(double intrinsic) {
        return (Vector3d.length(xx + intrinsic, xy, zx)
                + Vector3d.length(xy, yy + intrinsic, yz)
                + Vector3d.length(zx, yz, zz + intrinsic)) / 3;
    }

    ClassicInertia minus(ClassicInertia loss) {
        var next = new ClassicInertia();
        next.xx = xx - loss.xx;
        next.yy = yy - loss.yy;
        next.zz = zz - loss.zz;
        next.xy = xy - loss.xy;
        next.yz = yz - loss.yz;
        next.zx = zx - loss.zx;
        return next;
    }

    // The intrinsic moment per kg is shared by equally sized voxels.
    // Infer it once from the intact host, independently of any future loss.
    // A unit cube has at most 1/2 m² of squared distance from each axis.
    static final class Hull {
        private final double intrinsic;
        private ClassicInertia points;

        boolean rebuilt(Manifold.Body host) {
            double expected = moment(points, host.mass);
            // Same positional precision as the centre census. For a point at radius r,
            // the change in its second moment is bounded by kg (2 r epsilon + epsilon²).
            // The mean column length bounds trace/3, hence sum(kg r²) <= 1.5 M_scalar.
            double epsilon = 2e-6;
            double limit = epsilon * (2 * Math.sqrt(1.5 * expected * host.mass) + host.mass * epsilon);
            return Double.isFinite(limit) && Math.abs(expected - host.I.m00()) <= limit
                    && host.I.equals(new org.joml.Matrix3d().scaling(host.I.m00()));
        }

        Hull(Map<ContactMaterial.Cell, Double> masses, Manifold.Body body) {
            var r = new Vector3d();
            var first = new Vector3d();
            points = new ClassicInertia();
            double total = 0;
            // Identity-map order varies by JVM. A single changed low bit in
            // the initial moment propagates through every subsequent trial.
            var ordered = masses.keySet().toArray(ContactMaterial.Cell[]::new);
            Arrays.sort(ordered, Comparator.comparingInt(ContactMaterial.Cell::x)
                    .thenComparingInt(ContactMaterial.Cell::y).thenComparingInt(ContactMaterial.Cell::z));
            for (var c : ordered) {
                double kg = masses.get(c);
                if (!(kg > 0 && Double.isFinite(kg))) throw new IllegalArgumentException("invalid cell mass");
                r.set(c.x() + .5, c.y() + .5, c.z() + .5).sub(body.origin);
                first.fma(kg, r);
                points.add(kg, r);
                total += kg;
            }
            double measured = body.I.m00();
            double low = 0, high = total / 2;
            if (!(total > 0 && Double.isFinite(total) && total == body.mass && first.length() <= 2e-6 * total
                    && body.I.equals(new org.joml.Matrix3d().scaling(measured))
                    && points.project(low) <= measured && measured <= points.project(high)))
                throw new IllegalArgumentException("inconsistent Classic hull measurement");
            for (int i = 0; i < 52; i++) {
                double middle = (low + high) / 2;
                if (points.project(middle) < measured) low = middle;
                else high = middle;
            }
            intrinsic = (low + high) / (2 * total);
        }

        ClassicInertia remaining(ClassicInertia loss) {
            return points.minus(loss);
        }

        double moment(ClassicInertia next, double mass) {
            return next.project(mass * intrinsic);
        }

        void commit(ClassicInertia next) {
            points = next;
        }
    }
}
