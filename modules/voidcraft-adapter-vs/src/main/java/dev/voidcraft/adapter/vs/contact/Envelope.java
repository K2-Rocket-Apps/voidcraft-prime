package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.Manifold.Body;
import dev.voidcraft.adapter.vs.contact.Manifold.Node;

import org.joml.Vector3d;

/** Conservative lower bounds for native separation and one-step approach. */
final class Envelope {
    private Envelope() {}

    // Advisory for a previously claimed, protected level floor. Include even removed
    // cubes until the native geometry is known to have caught up. The caller supplies
    // a bound on point acceleration due to loads (including angular acceleration).
    // This predicts a possible crossing only. It cannot authorize work or release.
    static boolean floorWindow(Node[] hull, Body a, int floor, double seconds, double acceleration) {
        if (!valid(a) || hull.length == 0 || !(seconds >= 0 && acceleration >= 0
                && Double.isFinite(seconds + acceleration))) return false;
        var up = a.q.transformInverse(new Vector3d(0, 1, 0));
        // Vertical speed at r is vy + wz*rx - wx*rz. Project this linearized
        // endpoint into model coordinates so the minimum includes all 8 corners.
        var end = a.q.transformInverse(new Vector3d(seconds * a.spin.z, 1, -seconds * a.spin.x));
        double startHeight = a.p.y - floor - halfWidth(up);
        double halfTimeSquared = .5 * seconds * seconds;
        double endHeight = a.p.y - floor + seconds * a.v.y - halfWidth(end)
                - halfTimeSquared * acceleration;
        double curve = halfTimeSquared * a.spin.lengthSquared();
        var arm = new Vector3d();
        for (Node n : hull) {
            arm.set(n.c.x() + .5, n.c.y() + .5, n.c.z() + .5).sub(a.origin);
            // The acceleration remainder grows quadratically in time. The lower
            // bound is concave, so its minimum occurs at one of the endpoints.
            if (startHeight + arm.dot(up) <= 1e-7 ||
                    endHeight + arm.dot(end) <= curve * (arm.length() + Math.sqrt(.75)) + 1e-7)
                return true;
        }
        return false;
    }

    private static double halfWidth(Vector3d axis) {
        return .5 * (Math.abs(axis.x) + Math.abs(axis.y) + Math.abs(axis.z));
    }

    /** Section-aligned advisory survey, with exclusive upper bounds. */
    record Region(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    private static int section(double x, boolean upper) {
        double end = (upper ? Math.ceil(x / 16) : Math.floor(x / 16)) * 16;
        if (!(end >= Integer.MIN_VALUE && end <= Integer.MAX_VALUE))
            throw new IllegalArgumentException("invalid survey extent");
        return (int) end;
    }

    // Prefetch only. The caller bounds additional point acceleration from
    // loads and changes of spin. A collision can change both bounds, so
    // covered() must still check the live step against the acquired region.
    static Region forecast(Node[] hull, Body body, double seconds, double acceleration, double margin) {
        if (hull.length == 0 || !valid(body) || !(seconds >= 0 && acceleration >= 0 && margin >= 0)
                || !Double.isFinite(seconds + acceleration + margin))
            throw new IllegalArgumentException("invalid survey forecast");
        var lo = new Vector3d(Double.POSITIVE_INFINITY);
        var hi = new Vector3d(Double.NEGATIVE_INFINITY);
        bounds(hull, body, seconds, acceleration, margin, lo, hi);
        return new Region(section(lo.x, false), section(lo.y, false), section(lo.z, false),
                section(hi.x, true), section(hi.y, true), section(hi.z, true));
    }

    // A flight can outgrow its original survey during a turn. Check the
    // unsnapped swept bounds using the actual lever of every original cube.
    // The caller supplies a point acceleration bound for the interval.
    static boolean covered(Node[] hull, Body body, double seconds, double acceleration,
            Vector3d min, Vector3d max) {
        if (hull.length == 0 || !valid(body) || !(seconds >= 0 && acceleration >= 0)
                || !Double.isFinite(seconds + acceleration) || !min.isFinite() || !max.isFinite()) return false;
        var lo = new Vector3d(Double.POSITIVE_INFINITY);
        var hi = new Vector3d(Double.NEGATIVE_INFINITY);
        bounds(hull, body, seconds, acceleration, 0, lo, hi);
        return lo.x >= min.x && lo.y >= min.y && lo.z >= min.z
                && hi.x <= max.x && hi.y <= max.y && hi.z <= max.z;
    }

    private static void bounds(Node[] hull, Body body, double seconds, double acceleration,
            double margin, Vector3d lo, Vector3d hi) {
        var start = new Vector3d();
        var end = new Vector3d();
        double halfTimeSquared = .5 * seconds * seconds;
        double base = Math.sqrt(.75) + margin + halfTimeSquared * acceleration + 2e-7;
        double turn = halfTimeSquared * body.spin.lengthSquared();
        for (var node : hull) {
            var c = node.c;
            start.set(c.x() + .5, c.y() + .5, c.z() + .5).sub(body.origin).rotate(body.q);
            double pad = base + start.length() * turn;
            body.spin.cross(start, end).add(body.v);
            start.add(body.p);
            end.mul(seconds).add(start);
            for (int k = 0; k < 3; k++) {
                lo.setComponent(k, Math.min(lo.get(k), Math.min(start.get(k), end.get(k)) - pad));
                hi.setComponent(k, Math.max(hi.get(k), Math.max(start.get(k), end.get(k)) + pad));
            }
        }
    }

    static boolean covered(Node[] hull, Body body, double travel, Vector3d min, Vector3d max) {
        if (hull.length == 0 || !(travel >= 0 && Double.isFinite(travel))
                || !min.isFinite() || !max.isFinite()) return false;
        // Bound every original cube independently. A hull-wide sphere charges the entire
        // bow lever against lateral clearance. Never omit failed cells awaiting native rebuild.
        double pad = Math.sqrt(.75) + travel + 1e-7;
        var center = new Vector3d();
        for (var n : hull) {
            center.set(n.c.x() + .5, n.c.y() + .5, n.c.z() + .5)
                    .sub(body.origin).rotate(body.q).add(body.p);
            if (!(center.x - pad >= min.x && center.x + pad <= max.x
                    && center.y - pad >= min.y && center.y + pad <= max.y
                    && center.z - pad >= min.z && center.z + pad <= max.z)) return false;
        }
        return true;
    }

    record Box(Vector3d middle, Vector3d half) {
        static Box of(Node[] cells) {
            var lo = new Vector3d(Double.POSITIVE_INFINITY);
            var hi = new Vector3d(Double.NEGATIVE_INFINITY);
            var cell = new Vector3d();
            for (Node n : cells) {
                cell.set(n.c.x(), n.c.y(), n.c.z());
                lo.min(cell);
                hi.max(cell.add(1, 1, 1));
            }
            return new Box(lo.lerp(hi, .5, new Vector3d()), hi.sub(lo).mul(.5));
        }

        double project(Vector3d axis, Vector3d[] basis, int start) {
            return half.x * Math.abs(axis.dot(basis[start]))
                    + half.y * Math.abs(axis.dot(basis[start + 1]))
                    + half.z * Math.abs(axis.dot(basis[start + 2]));
        }

        double turn(Body body, double seconds) {
            // Every material point moves at most the arc length about the current centre of mass.
            double radius = middle.distance(body.origin) + half.length();
            return Math.min(2, seconds * body.spin.length()) * radius;
        }
    }

    // Reject only on a separating axis for the whole prediction window. The caller
    // supplies the margin for changes of velocity and contact-filter lead time.
    // Passing this broad phase alone never authorizes an impulse or material work.
    static boolean mayMeet(ContactSolver solver, Body a, Body b, double seconds, double margin) {
        if (!valid(a) || !valid(b) || solver.l.length == 0 || solver.r.length == 0
                || !(seconds >= 0 && margin >= 0 && Double.isFinite(seconds + margin))) return false;
        Box x = solver.boundsA, y = solver.boundsB;
        var offset = y.middle.sub(b.origin, new Vector3d()).rotate(b.q).add(b.p)
                .sub(x.middle.sub(a.origin, new Vector3d()).rotate(a.q).add(a.p));
        var travel = b.v.sub(a.v, new Vector3d()).mul(seconds);
        double pad = margin + x.turn(a, seconds) + y.turn(b, seconds) + 1e-7;
        var grid = solver.grid;
        grid.axes(a, b);
        double enter = 0, leave = 1;
        for (int i = 0; i < grid.axes.length; i++) {
            if (grid.span[i] == 0) continue;
            var axis = grid.axes[i];
            double span = x.project(axis, grid.axes, 0) + y.project(axis, grid.axes, 3) + pad;
            double start = offset.dot(axis), delta = travel.dot(axis);
            if (delta == 0) {
                if (Math.abs(start) > span) return false;
                continue;
            }
            double first = (-span - start) / delta, last = (span - start) / delta;
            enter = Math.max(enter, Math.min(first, last));
            leave = Math.min(leave, Math.max(first, last));
            if (enter > leave) return false;
        }
        return true;
    }

    // A stale, already separated pair can retain its filter without doing
    // more work. Include the complete original surveys at all orientations.
    // The caller bounds additional travel from loads and changes of centre.
    // This is never clearance for a release, a solve or an extrapolated pose.
    static boolean canPause(ContactSolver solver, Body priorA, Body priorB, Body a, Body b,
            double dt, double margin) {
        if (!(dt > 0 && dt <= .1 && margin >= 0 && Double.isFinite(margin))
                || !valid(priorA) || !valid(priorB) || !valid(a) || !valid(b)
                || solver.l.length == 0 || solver.r.length == 0) return false;
        double radius = sweepRadius(solver.boundsA, priorA, a) + sweepRadius(solver.boundsB, priorB, b);
        // Cover the observed chord in reverse, then the next host interval.
        // Either host may stop, so common translation cannot cancel.
        double back = a.p.distance(priorA.p) + b.p.distance(priorB.p);
        double ahead = (a.v.length() + b.v.length()) * dt;
        double needed = radius * (1 + 2e-6) + Math.max(back, ahead) + margin + 1e-7;
        return Double.isFinite(needed) && a.p.distance(b.p) > needed;
    }

    private static double sweepRadius(Box box, Body before, Body now) {
        return box.half.length() + Math.max(box.middle.distance(before.origin), box.middle.distance(now.origin));
    }

    // The admission spheres were centred on the original mass centres.
    // Losing a section can move those centres independently of the hulls.
    // Recheck all original cubes at the actual pose before restoring the
    // native filter, even if the game thread has acknowledged every edit.
    // The caller bounds additional point travel due to unmodelled loads over
    // the interval to the next opportunity to acquire a native filter.
    static double release(ContactSolver solver, Body a, Body b, int applied, double dt, double margin) {
        if (solver.receiptCount() != 0) return Double.NEGATIVE_INFINITY;
        return clearForRelease(solver, a, b, applied, dt, margin);
    }

    static double release(ContactSolver solver, Body a, Body b, int applied, double dt, double margin,
            ShedMass left, ShedMass right) {
        if (!(margin >= 0)) return Double.NEGATIVE_INFINITY;
        double drift = left.originError(solver, 0, a) + right.originError(solver, 1, b);
        return clearForRelease(solver, a, b, applied, dt, margin + drift);
    }

    private static double clearForRelease(ContactSolver solver, Body a, Body b, int applied, double dt, double margin) {
        if (applied != solver.failureCount || !valid(a) || !valid(b)
                || solver.l.length == 0 || solver.r.length == 0
                || !(dt > 0 && margin >= 0 && Double.isFinite(dt + margin)))
            return Double.NEGATIVE_INFINITY;
        var separation = b.p.sub(a.p, new Vector3d());
        var relative = b.v.sub(a.v, new Vector3d());
        if (!(separation.dot(relative) > 0)) return Double.NEGATIVE_INFINITY;
        // A rotating edge can close even when the centres move apart.
        // Bound the displacement of both points on every separating axis.
        double travel = dt * relative.length() + solver.boundsA.turn(a, dt)
                + solver.boundsB.turn(b, dt) + margin;
        if (!Double.isFinite(travel)) return Double.NEGATIVE_INFINITY;
        // For large travel avoid a cubic expansion of the lattice search.
        // Require whole-box separation throughout the swept interval instead.
        if (travel > 1)
            return mayMeet(solver, a, b, dt, margin) ? Double.NEGATIVE_INFINITY : clearance(solver, a, b);
        double gap = clearance(solver, a, b);
        return gap > travel ? gap : Double.NEGATIVE_INFINITY;
    }

    private static boolean valid(Body b) {
        return b.p.isFinite() && b.origin.isFinite() && b.v.isFinite() && b.spin.isFinite()
                && Math.abs(b.q.lengthSquared() - 1) < 1e-6;
    }

    // Candidate for ownership only. Positive means the original native
    // cubes are apart now but this interval can use up their separation.
    // Closing speed at the mass centres misses a spinning bow. Bound the
    // displacement of every point, including extra travel due to loads.
    // Policy, permissions and any actual work still require separate checks.
    static double entryGap(ContactSolver solver, Body a, Body b, double dt, double margin) {
        if (!(dt > 0 && dt <= .1) || !mayMeet(solver, a, b, dt, margin))
            return Double.NEGATIVE_INFINITY;
        double travel = dt * a.v.distance(b.v) + solver.boundsA.turn(a, dt)
                + solver.boundsB.turn(b, dt) + margin;
        if (!(travel > 0 && Double.isFinite(travel))) return Double.NEGATIVE_INFINITY;
        // A truncated lower bound can cause early acquisition, never late
        // acquisition. Keep the lattice scan bounded even for high speeds.
        double gap = clearance(solver, a, b, Math.min(1, travel + 2e-7));
        return gap > 0 && gap <= travel ? gap : Double.NEGATIVE_INFINITY;
    }

    static double clearance(ContactSolver solver, Body a, Body b) {
        return clearance(solver, a, b, 1);
    }

    // Entry and release have different questions. A one-metre lower bound
    // proves separation but cannot rule out contact two metres ahead.
    // The caller certifies survey coverage and supplies an upper bound on
    // relative point travel (translation, rotation and external loads).
    // Outside the tested search radius return no proof, never a truncated sweep.
    static double approach(ContactSolver solver, Body a, Body b, double travel) {
        if (!(travel > 0 && travel <= 6) || !valid(a) || !valid(b))
            return Double.NEGATIVE_INFINITY;
        return clearance(solver, a, b, travel + 2e-7);
    }

    private static double clearance(ContactSolver solver, Body a, Body b, double limit) {
        Manifold grid = solver.grid;
        if (grid.left.length == 0 || grid.right.length == 0) return Double.NEGATIVE_INFINITY;
        grid.axes(a, b);
        // Failed cells may still exist until edits and shape rebuilds finish. Use the
        // full original cubes, including cells with zero remaining material work.
        var centre = new Vector3d();
        var delta = new Vector3d();
        double gap = limit;
        for (var x : solver.l) {
            ContactSolver.placeCube(x, a);
            x.q.center.sub(b.p, centre);
            b.q.transformInverse(centre);
            centre.add(b.origin).sub(grid.lx + .5, grid.ly + .5, grid.lz + .5);
            int x0 = Math.max(0, (int) Math.ceil(centre.x - grid.span[3] - gap));
            int x1 = Math.min(grid.nx - 1, (int) Math.floor(centre.x + grid.span[3] + gap));
            int y0 = Math.max(0, (int) Math.ceil(centre.y - grid.span[4] - gap));
            int y1 = Math.min(grid.ny - 1, (int) Math.floor(centre.y + grid.span[4] + gap));
            int z0 = Math.max(0, (int) Math.ceil(centre.z - grid.span[5] - gap));
            int z1 = Math.min(grid.nz - 1, (int) Math.floor(centre.z + grid.span[5] + gap));
            for (int i = x0; i <= x1; i++)
                for (int j = y0; j <= y1; j++)
                    for (int k = solver.nextOriginal(i, j, z0, z1); k <= z1;
                            k = solver.nextOriginal(i, j, k + 1, z1)) {
                        if (solver.at(i, j, k) == null) continue;
                        // The lattice key already gives the original target centre.
                        delta.set(centre.x - i, centre.y - j, centre.z - k).rotate(b.q);
                        double separation = Double.NEGATIVE_INFINITY;
                        for (int d = 0; d < 15 && separation < gap; d++)
                            if (grid.span[d] > 0)
                                separation = Math.max(separation,
                                        Math.abs(delta.dot(grid.axes[d])) - grid.span[d]);
                        gap = Math.min(gap, separation);
                        if (gap <= 0) return gap;
                    }
        }
        return gap - 1e-7;
    }
}
