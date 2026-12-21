package dev.voidcraft.adapter.vs.contact;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * External loads already scheduled for one Classic interval, excluding this
 * contact. No incremental reads during solver retries. Forces are world
 * vectors. Arms and body torque are in the rotating body frame.
 */
public final class HostLoads {
    public record Point(Vector3dc arm, Vector3dc force) {
        public Point {
            arm = copy(arm);
            force = copy(force);
        }
    }

    private final Vector3d net, world, local;
    private final Point[] points;

    private static Vector3d copy(Vector3dc v) {
        if (!v.isFinite()) throw new IllegalArgumentException("nonfinite scheduled load");
        return new Vector3d(v);
    }

    public HostLoads(Vector3dc central, Vector3dc worldTorque, Vector3dc localTorque, List<Point> applied) {
        world = copy(worldTorque);
        local = copy(localTorque);
        net = copy(central);
        points = new Point[applied.size()];
        for (int i = 0; i < points.length; i++) {
            Point p = applied.get(i);
            points[i] = new Point(p.arm(), p.force());
            net.add(p.force());
        }
        if (!net.isFinite()) throw new IllegalArgumentException("nonfinite total");
    }

    /**
     * Snapshot the Classic queues before the host drains them. Paired point
     * queues are FIFO, with model-space arms already relative to the centre.
     * No deque, element or iterator is retained. A rotating force would also
     * require integration of the translational acceleration at each substep.
     */
    public static HostLoads queued(Collection<? extends Vector3dc> central,
            Collection<? extends Vector3dc> worldTorque, Collection<? extends Vector3dc> localForce,
            Collection<? extends Vector3dc> localTorque, Collection<? extends Vector3dc> forces,
            Collection<? extends Vector3dc> arms) {
        if (forces.size() != arms.size() || !localForce.isEmpty())
            throw new IllegalArgumentException("unsupported host queue");
        var applied = new ArrayList<Point>(forces.size());
        var positions = arms.iterator();
        for (var force : forces) applied.add(new Point(positions.next(), force));
        return new HostLoads(total(central), total(worldTorque), total(localTorque), applied);
    }

    private static Vector3d total(Collection<? extends Vector3dc> loads) {
        var sum = new Vector3d();
        for (var v : loads) sum.add(v);
        return sum;
    }

    boolean empty() {
        return points.length == 0 && net.lengthSquared() == 0
                && local.lengthSquared() == 0 && world.lengthSquared() == 0;
    }

    public Vector3d force() {
        return new Vector3d(net);
    }

    public Vector3d torque(Quaterniondc q) {
        return torque(q, new Vector3d(), new Vector3d());
    }

    private Vector3d torque(Quaterniondc q, Vector3d out, Vector3d arm) {
        q.transform(local, out).add(world);
        for (var p : points) out.add(q.transform(p.arm(), arm).cross(p.force()));
        return out;
    }

    ContactSolver.Pose.Drive predict(Vector3dc spin, Quaterniondc orientation, double dt, double inertia) {
        if (!(dt > 0 && inertia > 0 && Double.isFinite(dt) && Double.isFinite(inertia)))
            throw new IllegalArgumentException("invalid interval");
        return new ContactSolver.Pose.Drive(copy(spin), new Vector3d(), new Vector3d(),
                torque(orientation).mul(dt / inertia), this, inertia);
    }

    Vector3d integrate(Vector3d omega, Vector3d change, double dt, double inertia, Quaterniond rot) {
        var applied = new Vector3d();
        var lever = new Vector3d();
        var step = new Quaterniond();
        double half = dt / 40;
        for (int k = 0; k < 20; k++) {
            torque(rot, applied, lever).mul(dt / inertia);
            omega.fma(1. / 20, applied.add(change));
            step.set(half * omega.x, half * omega.y, half * omega.z, 1).normalize();
            rot.premul(step);
            omega.mul(1 / Math.sqrt(1 + half * half * omega.lengthSquared()));
        }
        rot.normalize();
        return omega;
    }
}
