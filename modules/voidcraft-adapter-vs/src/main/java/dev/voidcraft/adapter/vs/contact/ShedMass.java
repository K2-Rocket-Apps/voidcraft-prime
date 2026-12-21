package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Manifold.*;

import java.util.Map;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Classic scalar-inertia accounting. Track the linear and rotational kinetic energy
 * exported by failed material separately from the solver's material work.
 * The host retains linear velocity and spin at a mass update. The flux below
 * uses that convention without resolving individual debris trajectories.
 */
final class ShedMass {
    static final double ORIGIN_PRECISION = 2e-6;
    private final int side;
    private final Map<ContactMaterial.Cell, Double> mass;
    final Vector3d momentum = new Vector3d(), angular = new Vector3d();
    double energy;
    int lost;
    private int observed;
    private ContactSolver owner;
    private boolean finished;
    private double expectedMass;
    private final Vector3d expectedOrigin = new Vector3d();

    // A game-thread block edit and a native mass update are different events.
    // Use the same two-micrometre shipyard precision as the independent
    // mass census. Charge even accepted origin drift to the clearance margin.
    // A rebuilt origin can differ permanently from the independently
    // accumulated centroid. A correction is due only when the arm changes.
    // Envelope.release still checks native mass, inertia and centroid error.
    boolean settled(Vector3dc origin, Vector3dc previous) {
        return expectedOrigin.x - origin.x() == previous.x()
                && expectedOrigin.y - origin.y() == previous.y()
                && expectedOrigin.z - origin.z() == previous.z();
    }

    double originError(ContactSolver solver, int expectedSide, Body host) {
        if (side != expectedSide || solver != owner || !current(solver)
                || expectedMass != host.mass || !host.origin.isFinite()
                || classic != null && !classic.rebuilt(host)) return Double.POSITIVE_INFINITY;
        double error = host.origin.distance(expectedOrigin);
        return error <= ORIGIN_PRECISION ? error : Double.POSITIVE_INFINITY;
    }

    ShedMass(int side, Map<ContactMaterial.Cell, Double> mass) {
        if (side != 0 && side != 1) throw new IllegalArgumentException("invalid side");
        this.side = side;
        // Freeze the measured mass by survey identity across preflight and publication.
        this.mass = new java.util.IdentityHashMap<>();
        mass.forEach((cell, kg) -> {
            if (cell.side() == side) this.mass.put(cell, kg);
        });
    }

    private ClassicInertia.Hull classic;
    private double initialMass, expectedInertia;

    // Keep the model-space arm only after the host accepts this trial.
    // A refused reaction may be retried without advancing any ledger state.
    record Frame(Body body, Vector3d arm, Vector3d jump) {}

    private boolean rebuilt(Body host) {
        return host.origin.distance(expectedOrigin) <= ORIGIN_PRECISION && classic.rebuilt(host);
    }

    boolean matchesSurvey(Body host) {
        return classic != null && !finished && host.mass == expectedMass && rebuilt(host);
    }

    Frame frame(ContactSolver solver, Body host, Vector3dc velocity, Vector3dc spin, Vector3dc previousArm) {
        if (classic == null || !current(solver) || !(host.mass >= expectedMass && host.mass <= initialMass)
                || !host.p.isFinite() || !host.origin.isFinite() || !host.spin.isFinite()
                || !(Math.abs(host.q.lengthSquared() - 1) < 1e-8)
                || !host.I.isFinite() || !(host.I.m00() > 0)
                || !host.I.equals(new Matrix3d().scaling(host.I.m00()))
                || host.mass == expectedMass && !rebuilt(host)) {
            throw new IllegalArgumentException("inconsistent surviving hull sample");
        }

        var arm = expectedOrigin.sub(host.origin, new Vector3d());
        var offset = arm.rotate(host.q, new Vector3d());
        // The host retains centre velocity during a rebuild. Cancel only
        // the instantaneous lever change at the pre-drive angular speed.
        // Steering acts on the new lever for the rest of the interval.
        var shift = previousArm.sub(arm, new Vector3d()).rotate(host.q);
        var jump = host.spin.cross(shift, new Vector3d());
        var v = spin.cross(offset, new Vector3d()).add(velocity).add(jump);
        var center = offset.add(host.p);
        if (!center.isFinite() || !v.isFinite() || !spin.isFinite())
            throw new IllegalArgumentException("invalid surviving hull motion");
        return new Frame(new Body(center, expectedOrigin, host.q, v, spin, expectedMass,
                new Matrix3d().scaling(expectedInertia)), arm, jump);
    }

    static ShedMass classic(int side, Map<ContactMaterial.Cell, Double> mass, Body initial) {
        var ledger = new ShedMass(side, mass);
        ledger.classic = new ClassicInertia.Hull(ledger.mass, initial);
        ledger.expectedOrigin.set(initial.origin);
        ledger.expectedMass = initial.mass;
        ledger.initialMass = initial.mass;
        ledger.expectedInertia = initial.I.m00();
        return ledger;
    }

    // The native measurement can lag. The trial body passed to the solver
    // must already have been expressed about this ledger's surviving centre.
    private boolean represents(Body body) {
        return classic == null || body.mass == expectedMass
                && body.origin.equals(expectedOrigin) && classic.rebuilt(body);
    }

    private static final class Loss {
        ClassicInertia tensor;
        ClassicInertia next;
        final Vector3d first = new Vector3d(), r = new Vector3d(), shift = new Vector3d();
        double kg, moment, remaining, inertia;
        int count;

        boolean add(Body body, ContactMaterial.Cell cell, ShedMass source) {
            Double dm = source.mass.get(cell);
            if (dm == null || !(dm > 0 && Double.isFinite(dm))) return false;
            r.set(cell.x() + .5, cell.y() + .5, cell.z() + .5).sub(body.origin);
            if (source.classic != null) {
                if (tensor == null) tensor = new ClassicInertia();
                tensor.add(dm, r);
            }
            first.fma(dm, r);
            kg += dm;
            // One third of the trace of a unit cube's inertia about the old origin.
            moment += dm * (1. / 6 + 2. / 3 * r.lengthSquared());
            count++;
            return true;
        }

        boolean finish(Body body, ShedMass source) {
            if (count == 0) return true;
            remaining = body.mass - kg;
            if (!(remaining > 0 && Double.isFinite(remaining))) return false;
            first.div(-remaining, shift);
            moment += 2. / 3 * remaining * shift.lengthSquared();
            inertia = body.I.m00() - moment;
            if (tensor != null) {
                tensor.add(remaining, shift);
                next = source.classic.remaining(tensor);
                inertia = source.classic.moment(next, remaining);
                moment = body.I.m00() - inertia;
                if (!(moment >= 0)) return false;
            }
            return inertia > 0 && Double.isFinite(inertia) && shift.isFinite();
        }
    }

    // A two-survivor host command cannot represent a vanished body. Reject
    // this path before publication so terminal cases can use separate handling.
    static boolean check(ContactSolver solver, ContactSolver.Cuts cuts, ContactSolver.CutCheck permit,
            Body a, Body b, ShedMass left, ShedMass right) {
        if (left.side != 0 || right.side != 1 || !left.current(solver) || !right.current(solver)
                || solver.leftBody != a || solver.rightBody != b
                || !left.represents(a) || !right.represents(b)) return false;
        var first = new Loss();
        var second = new Loss();
        return cuts.check((cell, prior, remaining) -> permit.allow(cell, prior, remaining)
                && (remaining != 0 || (cell.side() == 0
                        ? first.add(a, cell, left)
                        : second.add(b, cell, right)))) && first.finish(a, left) && second.finish(b, right);
    }

    private boolean terminal(ContactSolver solver, Body body, Loss loss) {
        return loss.count > 0 && lost + loss.count == mass.size()
                && mass.size() == (side == 0 ? solver.l.length : solver.r.length)
                && loss.kg == body.mass;
    }

    // The owner must be able to retire a fully destroyed hull. Terrain cuts
    // still pass through the caller's permission and reservation checks.
    boolean checkFoundation(ContactSolver solver, ContactSolver.Cuts cuts, ContactSolver.CutCheck permit, Body body) {
        if (side != 0 || !current(solver) || solver.leftBody != body || !represents(body)
                || solver.rightBody.mass != Double.POSITIVE_INFINITY) return false;
        var loss = new Loss();
        return cuts.check((cell, prior, remaining) -> permit.allow(cell, prior, remaining)
                && (remaining != 0 || cell.side() != side || loss.add(body, cell, this)))
                && (terminal(solver, body, loss) || loss.finish(body, this));
    }

    private boolean current(ContactSolver solver) {
        return !finished && (owner == null || owner == solver) && observed == solver.receiptCount();
    }

    Body update(Body body, ContactSolver solver) {
        return consume(body, solver, false);
    }

    // Only an owner prepared to retire this body may accept its final failure.
    // An empty result is terminal. Never manufacture a zero-mass rigid body.
    java.util.Optional<Body> advance(Body body, ContactSolver solver) {
        return java.util.Optional.ofNullable(consume(body, solver, true));
    }

    private Body consume(Body body, ContactSolver solver, boolean allowTerminal) {
        if (!finished && !represents(body)) throw new IllegalStateException("stale surviving body");
        if (owner == null) {
            owner = solver;
            expectedMass = body.mass;
            expectedOrigin.set(body.origin);
        }
        if (owner != solver) throw new IllegalArgumentException("wrong contact history");
        int end = solver.receiptCount();
        if (finished) {
            if (!allowTerminal) throw new IllegalStateException("body retired");
            return null;
        }
        if (observed == end) return body;
        var loss = new Loss();
        for (int i = observed; i < end; i++) {
            var cell = solver.failure(i);
            if (cell.side() == side && !loss.add(body, cell, this))
                throw new IllegalArgumentException("bad voxel mass");
        }
        if (allowTerminal && terminal(solver, body, loss)) {
            // Export the exact residual rigid-body state. The scalar host tensor
            // can differ from a fresh sum over distant lattice coordinates.
            var linear = body.v.mul(body.mass, new Vector3d());
            momentum.add(linear);
            angular.add(body.p.cross(linear, new Vector3d())).add(body.I.transform(body.spin, new Vector3d()));
            energy += body.energy();
            lost += loss.count;
            observed = end;
            finished = true;
            return null;
        }
        if (!loss.finish(body, this)) throw new IllegalStateException("invalid surviving mass or inertia");
        if (loss.count == 0) {
            observed = end;
            return body;
        }
        double kg = loss.kg, moment = loss.moment;
        var nextOrigin = body.origin.add(loss.shift, new Vector3d());
        var position = body.p.add(loss.shift.rotate(body.q), new Vector3d());
        // First moment of the outgoing material about the world's origin.
        var exported = loss.first.rotate(body.q).fma(kg, body.p);
        momentum.fma(kg, body.v);
        angular.add(exported.cross(body.v)).fma(moment, body.spin);
        energy += .5 * (kg * body.v.lengthSquared() + moment * body.spin.lengthSquared());
        lost += loss.count;
        observed = end;
        if (classic != null) classic.commit(loss.next);
        expectedMass = loss.remaining;
        expectedInertia = loss.inertia;
        expectedOrigin.set(nextOrigin);
        return new Body(position, nextOrigin, body.q, body.v, body.spin, loss.remaining,
                new Matrix3d().scaling(loss.inertia));
    }
}
