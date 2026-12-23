package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/** The box of space a body sweeps in some time, and how fast its points move. */
final class Reach {

    final double[] low = new double[3];
    final double[] high = new double[3];
    /** Its centre of mass at the start, and the bigger of its speeds at the start and at the end. */
    private final double[] centre = new double[3];
    private final double[] speed = new double[6];

    private Reach() {
    }

    /** What a body sweeps when nothing touches it. */
    static Reach of(EngineBody body, Outside outside, double seconds, boolean first) {
        Reach reach = new Reach();
        BodyMotion motion = body.motion();
        double[] r = new double[9];
        Vec.matrix(motion.rotation(), r);
        double[] middle = new double[3];
        double[] half = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            middle[axis] = 0.5 * (body.low(axis) + body.end(axis));
            half[axis] = 0.5 * (body.end(axis) - body.low(axis));
        }
        double[] pivot = {motion.pivot().x(), motion.pivot().y(), motion.pivot().z()};
        double[] from = {body.mass().centre().x(), body.mass().centre().y(), body.mass().centre().z()};
        double far = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            double at = pivot[axis];
            double size = 0.0;
            reach.centre[axis] = pivot[axis];
            for (int k = 0; k < 3; k++) {
                at += r[3 * axis + k] * middle[k];
                size += Math.abs(r[3 * axis + k]) * half[k];
                reach.centre[axis] += r[3 * axis + k] * from[k];
            }
            reach.low[axis] = at - size;
            reach.high[axis] = at + size;
            double most = Math.abs(from[axis] - middle[axis]) + half[axis];
            far += most * most;
        }
        if (!body.fixed()) {
            FreeMotion free = new FreeMotion(motion, body.mass(), seconds, outside, first);
            double[] start = new double[6];
            double[] end = new double[6];
            Mover.put(start, free.startVelocity(), free.startSpin());
            Mover.put(end, free.finish().velocity(), free.finish().spin());
            double turned = Math.max(size(start, 3), size(end, 3)) * seconds * Math.sqrt(far);
            for (int axis = 0; axis < 3; axis++) {
                double moved = 0.5 * (start[axis] + end[axis]) * seconds;
                reach.low[axis] += Math.min(0.0, moved) - turned;
                reach.high[axis] += Math.max(0.0, moved) + turned;
            }
            System.arraycopy(size(start, 0) >= size(end, 0) ? start : end, 0, reach.speed, 0, 3);
            System.arraycopy(size(start, 3) >= size(end, 3) ? start : end, 3, reach.speed, 3, 3);
        }
        return reach;
    }

    /** What a ball sweeps on its way. */
    static Reach ball(WorldPoint middle, double radius, WorldVector way) {
        Reach reach = new Reach();
        double[] at = {middle.x(), middle.y(), middle.z()};
        double[] far = {way.x(), way.y(), way.z()};
        for (int axis = 0; axis < 3; axis++) {
            reach.centre[axis] = at[axis];
            reach.low[axis] = at[axis] + Math.min(0.0, far[axis]) - radius;
            reach.high[axis] = at[axis] + Math.max(0.0, far[axis]) + radius;
        }
        return reach;
    }

    private static double size(double[] of, int at) {
        return Math.sqrt(of[at] * of[at] + of[at + 1] * of[at + 1] + of[at + 2] * of[at + 2]);
    }

    boolean meets(Reach other) {
        for (int axis = 0; axis < 3; axis++) {
            if (low[axis] > other.high[axis] || other.low[axis] > high[axis]) {
                return false;
            }
        }
        return true;
    }

    /** Whether there may be ground where the body goes. */
    boolean near(GroundCells ground) {
        for (int y = section(low[1]); y <= section(high[1]); y++) {
            for (int z = section(low[2]); z <= section(high[2]); z++) {
                for (int x = section(low[0]); x <= section(high[0]); x++) {
                    if (ground.maybe(x, y, z)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int section(double at) {
        return (int) Math.floor(at) >> 4;
    }

    /** How far the surfaces of two bodies can move along each other in some seconds, 0 when they stay apart. */
    static double travel(Mover one, Mover other, double seconds, boolean first) {
        Reach a = of(one.body, one.outside, seconds, first);
        Reach b = other.body == null ? null : of(other.body, other.outside, seconds, first);
        if (b == null ? !a.near(other.ground) : !a.meets(b)) {
            return 0.0;
        }
        double most = 0.0;
        for (int corner = 0; corner < 8; corner++) {
            double[] at = new double[3];
            for (int axis = 0; axis < 3; axis++) {
                boolean low = (corner >> axis & 1) == 0;
                at[axis] = low ? b == null ? a.low[axis] : Math.max(a.low[axis], b.low[axis])
                        : b == null ? a.high[axis] : Math.min(a.high[axis], b.high[axis]);
            }
            double squared = 0.0;
            for (int axis = 0; axis < 3; axis++) {
                double speed = a.speedAt(at, axis) - (b == null ? 0.0 : b.speedAt(at, axis));
                squared += speed * speed;
            }
            most = Math.max(most, squared);
        }
        return Math.sqrt(most) * seconds;
    }

    private double speedAt(double[] at, int axis) {
        int j = (axis + 1) % 3;
        int k = (axis + 2) % 3;
        return speed[axis] + speed[3 + j] * (at[k] - centre[k]) - speed[3 + k] * (at[j] - centre[j]);
    }
}
