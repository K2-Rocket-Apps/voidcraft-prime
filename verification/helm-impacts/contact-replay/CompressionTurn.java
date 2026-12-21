package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.WrenchTest.vec;

import java.util.List;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Full Endeavour 5 pairs at reversal. Reconstruct the 20 poses independently
 * from recorded native velocities, scheduled loads and the submitted moment.
 * The host masses are fixed during each callback. Removed mass is exported after the solve.
 */
final class CompressionTurn {
    private static final double DT = 1. / 60;

    // Independent midpoint quadrature of the local quadratic reload work.
    private static void pressure() {
        int n = 600;
        for (double base : new double[]{0, .25, .75, 1}) {
            for (double a : new double[]{0, .3, .8, 1, 2}) {
                for (double b : new double[]{0, .01, .6, 1, 3}) {
                    double integral = 0;
                    for (int i = 0; i < n; i++) {
                        for (int j = 0; j < n; j++) {
                            double d = Math.max(base, 1 - (a * (i + .5) + b * (j + .5)) / n);
                            integral += d * d;
                        }
                    }
                    double actual = ClassicCompression.wedge(1, base, a, b);
                    if (!(actual >= base * base && actual <= 1)) throw new AssertionError("load fraction");
                    Replay.check(actual, integral / (n * n), 3e-6);
                    Replay.check(actual, ClassicCompression.wedge(.001, .001 * base, .001 * b, .001 * a), 1e-13);
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        pressure();
        // Late contacts can deform without breaking an additional block.
        // Require paid work and clearance, regardless of new failure count.
        AssertionError failure = null;
        for (boolean mixed : new boolean[]{false, true}) {
            try {
                FastPass.sustainedPair(mixed ? "vs3ab-turn.txt.gz" : "vs5am-turn.txt.gz",
                        mixed ? 18401 : 18365, mixed ? 18887 : 18515, mixed ? 2156 : 626, Double.NaN,
                        2, 0, (solver, a, b, data) -> check(solver, a, b, data, 2, 0));
            } catch (AssertionError e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
        }
        try {
            FastPass.sustainedPair("vs5an-turn.txt.gz", 18419, 18509, 402, Double.NaN,
                    2, 0, (solver, a, b, data) -> check(solver, a, b, data, 2, 0));
        } catch (AssertionError e) {
            if (failure == null) failure = e;
            else failure.addSuppressed(e);
        }
        if (failure != null) throw failure;
        run(2, 0);
        for (int axis = 0; axis < 3; axis++) {
            for (double change : new double[]{-.05, -.01, -.001, .001, .01, .05}) run(axis, change);
        }
    }

    private static void run(int axis, double change) throws Exception {
        FastPass.sustainedPair("vs5al-turn.txt.gz", 17849, 17993, 600, 6214762.385972396, axis, change,
                (solver, a, b, data) -> check(solver, a, b, data, axis, change));
        FastPass.sustainedPair("vs5ak-turn.txt.gz", 18515, 18659, 605, 3088454.4320431477, axis, change,
                (solver, a, b, data) -> check(solver, a, b, data, axis, change));
        FastPass.sustainedPair("vs5ag-turn.txt.gz", 18611, 18755, 602, 6269342.946127401, axis, change,
                (solver, a, b, data) -> check(solver, a, b, data, axis, change));
    }

    static void refuseShortBudget(ContactSolver solver, Manifold.Body a, Manifold.Body b, int budget) {
        double before = solver.receipts();
        var pa = new Vector3d(a.p);
        var pb = new Vector3d(b.p);
        int count = solver.receiptCount();
        // The endpoint-only solutions fit in 15 passes. They must not be submitted.
        var failed = solver.step(a, b, DT, budget, (work, cuts) -> {
            throw new AssertionError("premature authorization");
        }, work -> { throw new AssertionError("premature host submission"); });
        if (failed != null || before != solver.receipts() || count != solver.receiptCount()
                || !pa.equals(a.p) || !pb.equals(b.p)) throw new AssertionError("unpaid change");
    }

    static StepResult submit(ContactSolver solver, Manifold.Body a, Manifold.Body b, String dataKey, boolean requireFailure) {
        int[] counts = new int[2];
        double[] cost = new double[1];
        int first = solver.receiptCount();
        var proposed = new java.util.HashSet<ContactMaterial.Cell>();
        var out = solver.step(a, b, DT, 32, (work, cuts) -> {
            counts[0]++;
            return cuts.check((cell, before, remaining) -> {
                if (remaining == 0 && !proposed.add(cell)) throw new AssertionError("duplicate failure");
                cost[0] += before - remaining;
                return remaining >= 0 && before > remaining;
            });
        }, work -> {
            counts[1]++;
            Replay.check(cost[0], work, .01);
            return true;
        });
        if (out == null) throw new AssertionError("unresolved compression "
                + dataKey + " within 32 passes");
        if (counts[0] != 1 || counts[1] != 1) throw new AssertionError("expected one authorization and submission");
        if (out.firstReceipt() != first || out.receiptEnd() != solver.receiptCount() || (requireFailure && proposed.isEmpty()))
            throw new AssertionError("expected paid remnant failures");
        for (int i = first; i < out.receiptEnd(); i++)
            if (!proposed.remove(solver.failure(i))) throw new AssertionError("unapproved failure " + i);
        if (!proposed.isEmpty()) throw new AssertionError("uncommitted failure");
        return out;
    }

    private static void check(ContactSolver solver, Manifold.Body a, Manifold.Body b, List<String> data,
            int axis, double change) {
        var left = path(a, 0, data, solver.torqueA, axis, 0);
        var right = path(b, 1, data, solver.torqueB, axis, change);
        int worst = 0;
        for (int i = 0; i < 20; i++) {
            worst = Math.max(worst, solver.localOverlaps(left[i], right[i]));
        }
        if (worst > 0) throw new AssertionError("surviving pairs intersect inside Classic integration: " + worst);
    }

    // No MOTION record is emitted when the live callback refuses. Remove
    // the rotating arm from the pre-drive survivor velocity in that case.
    static Vector3d initial(List<String> data, int side) {
        if (data.stream().anyMatch(line -> line.startsWith("VCERODE MOTION ")))
            return vec(FastPass.row(data, "MOTION"), 7 + 3 * side);
        var sample = FastPass.row(data, "ACTIVE");
        var offset = vec(sample, 2 + 3 * side).sub(vec(FastPass.row(data, "CENTERS"), 3 * side));
        return vec(sample, 8 + 3 * side).sub(vec(FastPass.row(data, "REBASE"), 3 * side))
                .sub(vec(sample, 14 + 3 * side).cross(offset));
    }

    private static Manifold.Body[] path(Manifold.Body body, int side, List<String> data, Vector3d moment,
            int axis, double change) {
        var active = FastPass.row(data, "ACTIVE");
        var host = FastPass.row(data, "HOST");
        var in = FastPass.row(data, "INPUT");
        var centre = vec(FastPass.row(data, "CENTERS"), 3 * side);
        var arm = new Vector3d(body.origin).sub(vec(host, 3 * side));
        int j = 18 + 4 * side;
        var turn = new Quaterniond(in[j], in[j + 1], in[j + 2], in[j + 3]);
        var spin = vec(active, 14 + 3 * side);
        var velocity = initial(data, side);
        velocity.setComponent(axis, velocity.get(axis) + change);
        var end = body.p.sub(new Vector3d(arm).rotate(body.q), new Vector3d());
        // The mean of the 20 updated velocities includes 21/40 of the change.
        var dv = end.sub(centre).div(DT).sub(velocity).div(.525);
        var dw = body.inverse.transform(moment, new Vector3d()).mul(side == 0 ? -1 : 1);
        var prefix = data.stream().filter(line -> line.startsWith("VCLOAD ADD "))
                .map(line -> line.split(" ")).map(parts -> "VCLOAD ADD " + parts[2] + " " + parts[3] + " ")
                .findFirst().orElse("VCLOAD EMPTY BATCH ");
        var loads = WrenchTest.recorded(data, prefix + (side + 1) + " ");
        var states = new Manifold.Body[20];
        for (int i = 0; i < states.length; i++) {
            centre.fma(DT / 20, velocity.fma(.05, dv));
            spin.fma(.05, loads.torque(turn).mul(DT / host[6 + side]).add(dw));
            var inc = new Quaterniond(spin.x / 2400, spin.y / 2400, spin.z / 2400, 1).normalize();
            turn.premul(inc);
            spin.mul(inc.w);
            var point = centre.add(new Vector3d(arm).rotate(turn), new Vector3d());
            states[i] = new Manifold.Body(point, body.origin, turn, velocity, spin, body.mass, body.I);
        }
        Replay.check(states[19].p.distance(body.p), 0, .000001);
        Replay.check(Math.abs(states[19].q.dot(body.q)), 1, 1e-10);
        return states;
    }
}
