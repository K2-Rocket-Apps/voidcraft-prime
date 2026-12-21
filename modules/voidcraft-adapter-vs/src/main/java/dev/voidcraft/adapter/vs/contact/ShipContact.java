package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.Manifold.Body;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Classic host boundary for one isolated pair, in survey order. The adapter owns the
 * native filter and samples each ship once per callback. No world objects cross into
 * the solver. Only receipt reads and confirmations belong on the server thread.
 */
public final class ShipContact {
    public record Sample(Vector3dc center, Vector3dc origin, Quaterniondc rotation, Vector3dc velocity,
            Vector3dc spin, double mass, Matrix3dc inertia) {
        private Body body() {
            if (!(mass > 0 && Double.isFinite(mass) && center.isFinite() && origin.isFinite()
                    && Math.abs(rotation.lengthSquared() - 1) < 1e-8 && velocity.isFinite()
                    && spin.isFinite() && inertia.isFinite() && inertia.m00() > 0))
                throw new IllegalArgumentException("invalid host sample");
            return new Body(center, origin, rotation, velocity, spin, mass, inertia);
        }
    }

    /** World-space force and total torque, drive lever, other central force and gravity. */
    public record Drive(Vector3dc force, Vector3dc torque, Vector3dc lever, Vector3dc air, Vector3dc gravity,
            HostLoads scheduled) {
        public Drive {
            if (scheduled != null && (force.lengthSquared() != 0 || torque.lengthSquared() != 0
                    || lever.lengthSquared() != 0 || air.lengthSquared() != 0))
                throw new IllegalArgumentException("scheduled and estimated loads cannot be combined");
        }

        public Drive(Vector3dc force, Vector3dc torque, Vector3dc lever, Vector3dc air, Vector3dc gravity) {
            this(force, torque, lever, air, gravity, null);
        }

        public static Drive measured(HostLoads loads, Vector3dc gravity) {
            var zero = new Vector3d();
            return new Drive(zero, zero, zero, zero, gravity, Objects.requireNonNull(loads));
        }

        private ContactSolver.Pose.Drive apply(Body host, Body active, double dt) {
            if (!(force.isFinite() && torque.isFinite() && lever.isFinite() && air.isFinite() && gravity.isFinite()))
                throw new IllegalArgumentException("invalid external load");
            // Classic averages the updated speeds of twenty semi-implicit substeps.
            double mean = 21.0 / 40;
            var prediction = scheduled == null ? null : scheduled.predict(host.spin, host.q, dt, host.I.m00());
            var angular = prediction == null ? host.inverse.transform(torque, new Vector3d()).mul(dt)
                    : prediction.angularChange();
            active.spin.fma(mean, angular);
            var offset = active.p.sub(host.p, new Vector3d());
            active.v.fma(mean * dt / host.mass, scheduled == null ? force : scheduled.force());
            if (scheduled == null) active.v.fma(mean * dt / host.mass, air);
            active.v.fma(mean * dt, gravity).add(active.spin.sub(host.spin, new Vector3d()).cross(offset));
            if (prediction != null) return prediction;
            return new ContactSolver.Pose.Drive(host.spin, new Vector3d(lever),
                    new Vector3d(force).mul(dt / host.I.m00()), angular);
        }
    }

    public record Survivor(double mass, double inertia, Vector3dc origin, Vector3dc previousArm,
            Quaterniondc rotation, Vector3dc spin) { }

    /** J acts on the right ship. The left ship receives -J and -leftMoment. */
    public record Proposal(Vector3dc impulse, Vector3dc leftMoment, Vector3dc rightMoment,
            Vector3dc relative, Survivor left, Survivor right) { }

    /** Both review and permission must be side-effect free. Only submit can apply forces. */
    public interface Reaction {
        boolean review(Proposal proposal);
        boolean submit();
    }

    @FunctionalInterface
    public interface Permission {
        boolean allow(ContactMaterial.Cell cell, double before, double after);
    }

    /**
     * Joules for this interval. Export is separate from irreversible contact work.
     * Both the geometry and energy ledgers use the same server acknowledgement
     * count at commit. A later live read can already include more edits.
     */
    public record Result(double work, double material, double exported, int passes, int first, int end,
            int applied, Geometry geometry) { }

    /** World point, corresponding model origin and rotation at the end of the accepted sweep. */
    public record Lattice(double x, double y, double z, double ox, double oy, double oz,
            double qx, double qy, double qz, double qw) {
        private Lattice(Body b) {
            this(b.p.x, b.p.y, b.p.z, b.origin.x, b.origin.y, b.origin.z, b.q.x, b.q.y, b.q.z, b.q.w);
        }
    }

    /**
     * Sparse changes to both hulls at one accepted physics boundary. Apply in
     * step order to the same initial survey and history. A zero remainder
     * removes the cell, even if a world edit is still awaiting confirmation.
     * Other entries replace the local shape, never the material or its mass.
     * A consumer that loses a frame must resynchronize before advancing.
     */
    public record Geometry(long step, Lattice left, Lattice right, List<Residual> changes) {
        public Geometry {
            changes = List.copyOf(changes);
        }
    }

    // The solver reuses trial vectors. Copy only the final contact set,
    // before the committed nodes are overwritten. Never publish this list
    // through the permission callback or on a rejected host submission.
    private void collectGeometry(List<Residual> changes) {
        for (var trial : solver.active) {
            var prior = trial.q;
            if (prior.left <= 0 || (trial.left == prior.left && trial.size.equals(prior.size)
                    && trial.offset.equals(prior.shift))) continue;
            changes.add(new Residual(prior.c, trial.left, trial.size.x, trial.size.y, trial.size.z,
                    trial.offset.x, trial.offset.y, trial.offset.z));
        }
    }

    private final ContactSolver solver;
    private final ContactEdits edits;
    private final ShedMass left, right;
    private final Vector3d previousA = new Vector3d(), previousB = new Vector3d();
    private final Object lifecycle = new Object();
    private final CountDownLatch retired = new CountDownLatch(1);
    private volatile boolean stopping;
    private volatile boolean busy;
    private boolean loaded;
    private Body observedA, observedB;
    private double observedDelta;
    private long interrupted;
    private boolean stale;

    private boolean repeated(Body a, Body b) {
        return observedA != null && (ContactSolver.stalled(observedA, a, observedDelta, solver.boundsA)
                || ContactSolver.stalled(observedB, b, observedDelta, solver.boundsB));
    }

    public ShipContact(List<ContactMaterial.Cell> cells, Map<ContactMaterial.Cell, Double> weights,
            Sample a, Sample b) {
        var kg = new IdentityHashMap<>(weights);
        if (kg.size() != cells.size()) throw new IllegalArgumentException("incomplete ship census");
        for (var cell : cells) {
            var mass = kg.get(cell);
            if (!(mass != null && mass > 0 && Double.isFinite(mass)))
                throw new IllegalArgumentException("missing voxel mass");
        }
        left = ShedMass.classic(0, kg, a.body());
        right = ShedMass.classic(1, kg, b.body());
        solver = new ContactSolver(cells);
        edits = new ContactEdits(solver);
    }

    /**
     * Material from one sealed side. Retain just the nodes, never the contact
     * solver, its opposing ship or the old impulses. Once sealed, neither
     * the remaining work nor the dimensions of these nodes can change.
     */
    public static final class History {
        private final Manifold.Node[] source;

        private History(Manifold.Node[] source) {
            this.source = source;
        }

        // Rebuild only material. The next survey supplies mass, pose, loads and new receipt storage.
        static History fromArchive(List<Residual> rows) {
            var nodes = new Manifold.Node[rows.size()];
            int count = 0;
            for (var r : rows) {
                if (r.remaining() == 0) continue;
                var node = new Manifold.Node(r.cell());
                node.left = r.remaining();
                node.size.set(r.width(), r.height(), r.depth());
                node.shift.set(r.dx(), r.dy(), r.dz());
                nodes[count++] = node;
            }
            return new History(java.util.Arrays.copyOf(nodes, count));
        }

        void restore(Manifold.Node[] target) {
            ContactSolver.restore(source, target, ContactMaterial.Cell::sameStructure);
        }
    }

    /** Capture on the physics thread after native release and delivery. */
    public History history(int side) {
        if (busy || !edits.drained()) throw new IllegalStateException("unfinished contact");
        return switch (side) {
            case 0 -> new History(solver.grid.left);
            case 1 -> new History(solver.grid.right);
            default -> throw new IllegalArgumentException("unknown hull");
        };
    }

    /**
     * The owner supplies each history by ship identity, or null for a fresh
     * hull. Check the whole new survey before returning a usable contact.
     */
    public static ShipContact resume(List<ContactMaterial.Cell> cells, Map<ContactMaterial.Cell, Double> weights,
            Sample a, Sample b, History first, History second) {
        if (first != null && second != null && first.source == second.source)
            throw new IllegalArgumentException("duplicate hull history");
        var next = new ShipContact(cells, weights, a, b);
        if (first != null) first.restore(next.solver.grid.left);
        if (second != null) second.restore(next.solver.grid.right);
        return next;
    }

    public boolean mayMeet(Sample a, Sample b, double horizon, double margin) {
        return Envelope.mayMeet(solver, a.body(), b.body(), horizon, margin);
    }

    /** Filter lead check for an eligible pair. Margin bounds extra point travel in metres. */
    public double entryGap(Sample a, Sample b, double seconds, double margin) {
        if (stopping || busy || observedA != null || solver.failureCount != 0 || edits.drained())
            return Double.NEGATIVE_INFINITY;
        var first = a.body();
        var second = b.body();
        double gap = Envelope.entryGap(solver, first, second, seconds, margin);
        // An index can outlive its mass census. Recheck before asking
        // Classic to disable a contact the first step would have to veto.
        return gap > 0 && left.matchesSurvey(first) && right.matchesSurvey(second)
                ? gap : Double.NEGATIVE_INFINITY;
    }

    public double clearance(Sample a, Sample b) {
        return Envelope.clearance(solver, a.body(), b.body());
    }

    public double releaseGap(Sample a, Sample b, double dt, double margin) {
        if (stopping || busy || stale || loaded || !left.settled(a.origin(), previousA)
                || !right.settled(b.origin(), previousB))
            return Double.NEGATIVE_INFINITY;
        var first = a.body();
        var second = b.body();
        return repeated(first, second) ? Double.NEGATIVE_INFINITY
                : Envelope.release(solver, first, second, edits.applied(), dt, margin, left, right);
    }

    private static Survivor survivor(Body body, Vector3d prior, ContactSolver.Pose end) {
        return new Survivor(body.mass, body.I.m00(), new Vector3d(body.origin),
                new Vector3d(prior), new Quaterniond(end.rot), new Vector3d(end.terminalSpin));
    }

    /** A refusal returns null. The caller must retain ownership and handle the failed interval. */
    public Result step(long id, Sample a, Sample b, Drive driveA, Drive driveB, double dt, int budget,
            Permission permission, Reaction reaction) {
        Objects.requireNonNull(permission);
        Objects.requireNonNull(reaction);
        if (!(dt > 0 && Double.isFinite(dt) && budget > 0)) throw new IllegalArgumentException("invalid interval");
        synchronized (lifecycle) {
            if (busy) throw new IllegalStateException("nested host callback");
            if (stopping) return null;
            busy = true;
        }
        try {
            var hostA = a.body();
            var hostB = b.body();
            edits.requireAvailable(id);
            // Only a corrected sample of the same interval may retry a
            // frozen pose. A later step cannot prove the missing sweep.
            if (stale && interrupted != id) return null;
            if (repeated(hostA, hostB)) {
                interrupted = id;
                stale = true;
                return null;
            }
            var first = left.frame(solver, hostA, hostA.v, hostA.spin, previousA);
            var second = right.frame(solver, hostB, hostB.v, hostB.spin, previousB);
            var l = first.body();
            var r = second.body();
            solver.u.track(first, hostA.v);
            solver.v.track(second, hostB.v);
            solver.u.drive = driveA.apply(hostA, l, dt);
            solver.v.drive = driveB.apply(hostB, r, dt);
            var relative = r.v.sub(l.v, new Vector3d());
            boolean correction = first.jump().lengthSquared() + second.jump().lengthSquared()
                    + first.arm().lengthSquared() + second.arm().lengthSquared() > 0;
            var changes = new ArrayList<Residual>();
            var out = edits.commit(id, l, r, dt, budget, (work, cuts) -> {
                if (!ShedMass.check(solver, cuts, permission::allow, l, r, left, right)) return false;
                collectGeometry(changes);
                if (work == 0 && !correction) return true;
                return reaction.review(new Proposal(new Vector3d(solver.j), new Vector3d(solver.torqueA),
                        new Vector3d(solver.torqueB), new Vector3d(relative),
                        survivor(l, previousA, solver.u),
                        survivor(r, previousB, solver.v)));
            }, work -> work == 0 && !correction || reaction.submit());
            if (out == null) return null;
            int applied = edits.applied();
            double beforeA = left.energy, beforeB = right.energy;
            left.update(l, solver);
            right.update(r, solver);
            previousA.set(first.arm());
            previousB.set(second.arm());
            observedA = hostA;
            observedB = hostB;
            observedDelta = dt;
            stale = false;
            loaded = out.spent() > 0;
            return new Result(out.spent(), out.materialWork(), (left.energy - beforeA) + (right.energy - beforeB),
                    out.passes(), out.firstReceipt(), out.receiptEnd(), applied,
                    new Geometry(id, new Lattice(l), new Lattice(r), changes));
        } finally {
            synchronized (lifecycle) {
                busy = false;
                if (stopping) finishRetirement();
            }
        }
    }

    private void finishRetirement() {
        edits.seal();
        retired.countDown();
    }

    /**
     * Terminal server stop only. Fence new work and optionally allow the
     * in-flight producer to finish publishing within the shutdown deadline.
     * Never wait while holding the gate. This says nothing about delivery.
     */
    public boolean retire(long waitNanos) {
        if (waitNanos < 0) throw new IllegalArgumentException("negative wait");
        synchronized (lifecycle) {
            stopping = true;
            if (!busy) {
                finishRetirement();
                return true;
            }
        }
        if (waitNanos == 0) return false;
        try {
            return retired.await(waitNanos, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Model-space dimensions and shift from the centre of the original voxel. */
    public record Residual(ContactMaterial.Cell cell, double remaining,
            double width, double height, double depth, double dx, double dy, double dz) { }

    /**
     * Terminal snapshot for a recovery writer. A confirmation may race the
     * handoff but can never move this snapshot's acknowledgement boundary.
     * Taking the snapshot is constant time. Read it in slices or on a worker,
     * then release it. Its backing arrays live until the writer finishes.
     */
    public static final class Snapshot {
        private final Manifold.Node[] first, second;
        private final ContactEdits edits;
        private final int applied;

        private Snapshot(ShipContact pair) {
            first = pair.solver.grid.left;
            second = pair.solver.grid.right;
            edits = pair.edits;
            applied = edits.applied();
        }

        private Manifold.Node[] cells(int side) {
            return switch (side) {
                case 0 -> first;
                case 1 -> second;
                default -> throw new IllegalArgumentException("unknown hull");
            };
        }

        public int count(int side) { return cells(side).length; }
        public int issued() { return edits.issued(); }
        public int applied() { return applied; }
        public long failedAt(int index) { return edits.step(index); }
        public ContactMaterial.Cell failure(int index) { return edits.cell(index); }

        public Residual at(int side, int index) {
            var node = cells(side)[index];
            return new Residual(node.c, node.left, node.size.x, node.size.y, node.size.z,
                    node.shift.x, node.shift.y, node.shift.z);
        }
    }

    /** No partial step can enter the snapshot, including one still submitting its forces. */
    public Snapshot snapshot() {
        if (retired.getCount() != 0) throw new IllegalStateException("contact producer still active");
        return new Snapshot(this);
    }

    /**
     * Terminal server shutdown only, after retiring this pair from dispatch.
     * Refuse new intervals even if a host submission is still publishing.
     * Never wait on physics or hold the gate while calling either host.
     * False leaves the contact owned for a later poll or durable recovery.
     * Only the normal, revalidating server writer may acknowledge the tail.
     */
    public boolean stopAndDrain(EditWindow window, java.util.function.LongSupplier clock, Runnable writer) {
        if (!retire(0)) return false;
        if (!edits.drained()) window.drain(clock, writer);
        return edits.drained();
    }

    public void seal() { edits.seal(); }
    public int issued() { return edits.issued(); }
    public int applied() { return edits.applied(); }
    public boolean drained() { return edits.drained(); }
    public ContactMaterial.Cell cell(int index) { return edits.cell(index); }
    public long failedAt(int index) { return edits.step(index); }
    public void confirm(int index, ContactMaterial.Cell cell) { edits.confirm(index, cell); }
}
