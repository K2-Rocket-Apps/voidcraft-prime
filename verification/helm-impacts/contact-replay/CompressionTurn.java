package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.WrenchTest.vec;

import java.util.List;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Full Endeavour 5 pairs at reversal. Reconstruct the 20 poses independently
 * from recorded native velocities, scheduled loads and the submitted moment.
 * Both intervals have fixed mass, one has a rotating torque and point force.
 */
final class CompressionTurn {
    private static final double DT = 1. / 60;

    public static void main(String[] args) throws Exception {
        FastPass.sustainedPair("vs5ak-turn.txt.gz", 18515, 18659, 605, 5373663.401511082,
                (solver, a, b, data) -> check(solver, a, b, data, 2, 0));
        run(2, 0);
        for (int axis = 0; axis < 3; axis++) {
            for (double change : new double[]{-.05, -.01, -.001, .001, .01, .05}) run(axis, change);
        }
    }

    private static void run(int axis, double change) throws Exception {
        FastPass.sustainedPair("vs5ag-turn.txt.gz", 18611, 18755, 602, 1.0069290197308091E7, axis, change,
                (solver, a, b, data) -> check(solver, a, b, data, axis, change));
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
        var velocity = vec(FastPass.row(data, "MOTION"), 7 + 3 * side);
        velocity.setComponent(axis, velocity.get(axis) + change);
        var end = body.p.sub(new Vector3d(arm).rotate(body.q), new Vector3d());
        // The mean of the 20 updated velocities includes 21/40 of the change.
        var dv = end.sub(centre).div(DT).sub(velocity).div(.525);
        var dw = body.inverse.transform(moment, new Vector3d()).mul(side == 0 ? -1 : 1);
        var loads = WrenchTest.recorded(data, "VCLOAD ADD 144 18659 " + (side + 1) + " ");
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
