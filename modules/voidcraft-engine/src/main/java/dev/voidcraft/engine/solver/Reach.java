package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;

/** The box of space a body sweeps in some time, and how fast its points move. */
final class Reach {

    private static final double[] NO_TURN = {1, 0, 0, 0, 1, 0, 0, 0, 1};

    final double[] low = new double[3];
    final double[] high = new double[3];
    /** Its centre of mass at the start, and its speeds at the two ends of the stroke. */
    private final double[] centre = new double[3];
    private final double[] start = new double[6];
    private final double[] end = new double[6];
    private boolean accelerated;
    /** Her box in her own axes: how she lies, its middle in the region and half its size. Null for a ball. */
    private double[] r;
    private final double[] middle = new double[3];
    private final double[] half = new double[3];
    /** How far her centre goes, and how far her farthest corner may turn. */
    private final double[] way = new double[3];
    /** The offset from the straight chord halfway through an accelerated stroke. */
    private final double[] bend = new double[3];
    private double turned;

    private Reach() {
    }

    /** What a body sweeps when nothing touches it. */
    static Reach of(EngineBody body, Outside outside, double seconds, boolean first) {
        return of(body, List.of(), outside, seconds, first);
    }

    /** What a body and the boxes around it sweep when nothing touches them. */
    static Reach of(EngineBody body, List<Shield> around, Outside outside, double seconds, boolean first) {
        Reach reach = new Reach();
        BodyMotion motion = body.motion();
        double[] r = new double[9];
        Vec.matrix(motion.rotation(), r);
        reach.r = r;
        double[] middle = new double[3];
        double[] half = reach.half;
        for (int axis = 0; axis < 3; axis++) {
            double low = body.low(axis);
            double high = body.end(axis);
            for (Shield shield : around) {
                if (shield.there()) {
                    low = Math.min(low, shield.low[axis]);
                    high = Math.max(high, shield.high[axis]);
                }
            }
            middle[axis] = 0.5 * (low + high);
            half[axis] = 0.5 * (high - low);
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
            reach.middle[axis] = at;
            reach.low[axis] = at - size;
            reach.high[axis] = at + size;
            double most = Math.abs(from[axis] - middle[axis]) + half[axis];
            far += most * most;
        }
        if (!body.fixed()) {
            FreeMotion free = new FreeMotion(motion, body.mass(), seconds, outside, first);
            double[] start = reach.start;
            double[] end = reach.end;
            Mover.put(start, free.startVelocity(), free.startSpin());
            Mover.put(end, free.finish().velocity(), free.finish().spin());
            reach.turned = Math.max(size(start, 3), size(end, 3)) * seconds * Math.sqrt(far);
            for (int axis = 0; axis < 3; axis++) {
                double moved = 0.5 * (start[axis] + end[axis]) * seconds;
                reach.way[axis] = moved;
                double bend = (start[axis] - end[axis]) * seconds / 8;
                reach.bend[axis] = bend;
                reach.low[axis] += Math.min(0.0, moved) + Math.min(0.0, bend) - reach.turned;
                reach.high[axis] += Math.max(0.0, moved) + Math.max(0.0, bend) + reach.turned;
            }
            if (outside.loads().isEmpty()) {
                // With no external load her angular momentum is fixed. Use the faster
                // free spin over the part, as for the bound on the turning box above.
                if (size(start, 3) >= size(end, 3)) {
                    System.arraycopy(start, 3, end, 3, 3);
                } else {
                    System.arraycopy(end, 3, start, 3, 3);
                }
            }
            reach.accelerated = !java.util.Arrays.equals(start, end);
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

    /** Whether a cell is in the box or no farther from it than this. */
    boolean holds(BlockCell cell, double near) {
        double[] at = {cell.x(), cell.y(), cell.z()};
        for (int axis = 0; axis < 3; axis++) {
            if (at[axis] + 1.0 < low[axis] - near || at[axis] > high[axis] + near) {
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

    /**
     * The source's section hint is conservative. Before shortening a step for the ground, confirm that
     * the swept box can actually reach solid cells. Otherwise two identical empty worlds give different
     * integration intervals for the same ship collision. Reuse the group's cached terrain reads.
     */
    private boolean nearSolid(GroundCells ground) {
        int x0 = (int) Math.floor(Math.nextDown(low[0]));
        int y0 = (int) Math.floor(Math.nextDown(low[1]));
        int z0 = (int) Math.floor(Math.nextDown(low[2]));
        int x1 = (int) Math.floor(high[0]);
        int y1 = (int) Math.floor(high[1]);
        int z1 = (int) Math.floor(high[2]);
        for (int y = y0 >> 4; y <= y1 >> 4; y++) {
            for (int z = z0 >> 4; z <= z1 >> 4; z++) {
                for (int x = x0 >> 4; x <= x1 >> 4; x++) {
                    if (ground.maybe(x, y, z) && ground.hasSolid(
                            Math.max(x0, x << 4), Math.max(y0, y << 4), Math.max(z0, z << 4),
                            Math.min(x1, (x << 4) + 15), Math.min(y1, (y << 4) + 15), Math.min(z1, (z << 4) + 15))) {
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

    /**
     * How far the surfaces of two bodies can move along each other in some seconds, 0 when they stay apart. For two
     * bodies it does not depend on the axes of the region, so that a crash is the same whichever way it faces.
     */
    static double travel(Mover one, Mover other, double seconds, boolean first) {
        return travel(one, other, seconds, first, true);
    }

    /** Omitting shields measures the hulls in the same two body frames, even in a rotated region. */
    static double travel(Mover one, Mover other, double seconds, boolean first, boolean shields) {
        return sweep(one, other, seconds, first, shields, false).total();
    }

    /** Bound on all travel and on motion across a contact face, in metres. */
    record Sweep(double total, double across) {
        static final Sweep NONE = new Sweep(0.0, 0.0);
    }

    static Sweep sweep(Mover one, Mover other, double seconds, boolean first, boolean shields, boolean edges) {
        Reach a = of(one.body, shields && other.body != null ? one.shields : List.of(), one.outside, seconds, first);
        if (other.body == null) {
            double way = a.nearSolid(other.ground)
                    ? seconds * a.fastest(null, NO_TURN, new double[3], a.low, a.high, false).total() : 0.0;
            return new Sweep(way, way);
        }
        Reach b = of(other.body, shields ? other.shields : List.of(), other.outside, seconds, first);
        if (!a.meets(b)) {
            return Sweep.NONE;
        }
        // Both are bounds for the place where the two can touch. When only the boxes in the region's axes meet, they
        // stay apart, and any small number says so.
        Sweep oneWay = a.fastest(b, edges);
        Sweep otherWay = b.fastest(a, edges);
        double speed = Math.max(Double.MIN_NORMAL, Math.min(oneWay.total(), otherWay.total()));
        double across = Math.min(speed, Math.max(oneWay.across(), otherWay.across()));
        return new Sweep(seconds * speed, seconds * across);
    }

    /** The fastest the two move against each other in the part of this body's own box where the other one can be. */
    private Sweep fastest(Reach other, boolean edges) {
        double[] turn = new double[9];
        Vec.transposedTimes(r, other.r, turn);
        double[] low = new double[3];
        double[] high = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            double at = 0.0;
            double moved = 0.0;
            double curve = 0.0;
            double size = turned + other.turned;
            for (int k = 0; k < 3; k++) {
                at += r[3 * k + axis] * (other.middle[k] - middle[k]);
                moved += r[3 * k + axis] * (other.way[k] - way[k]);
                curve += r[3 * k + axis] * (other.bend[k] - bend[k]);
                size += Math.abs(turn[3 * axis + k]) * other.half[k];
            }
            low[axis] = Math.max(-half[axis], at + Math.min(0.0, moved) + Math.min(0.0, curve) - size);
            high[axis] = Math.min(half[axis], at + Math.max(0.0, moved) + Math.max(0.0, curve) + size);
            if (low[axis] > high[axis]) {
                return Sweep.NONE;
            }
        }
        return fastest(other, r, middle, low, high, edges);
    }

    /** The fastest of the eight corners of a box against another body, or against what stands still. */
    private Sweep fastest(Reach other, double[] turn, double[] from, double[] low, double[] high,
            boolean edges) {
        double most = 0.0;
        double[] across = edges ? new double[3] : null;
        double[] relative = new double[3];
        double[] at = new double[3];
        double[] local = new double[3];
        int samples = accelerated || other != null && other.accelerated ? 2 : 1;
        for (int corner = 0; corner < 8; corner++) {
            System.arraycopy(from, 0, at, 0, 3);
            for (int k = 0; k < 3; k++) {
                double along = (corner >> k & 1) == 0 ? low[k] : high[k];
                for (int axis = 0; axis < 3; axis++) {
                    at[axis] += turn[3 * axis + k] * along;
                }
            }
            // Always subtract the two speeds at the same instant. A fast common
            // velocity can make both bodies fastest at the instant they have no relative motion.
            for (int time = 0; time < samples; time++) {
                double squared = 0.0;
                for (int axis = 0; axis < 3; axis++) {
                    double speed = speedAt(at, axis, time)
                            - (other == null ? 0.0 : other.speedAt(at, axis, time));
                    relative[axis] = speed;
                    squared += speed * speed;
                }
                if (edges) {
                    // FaceClip integrates travel along a face normal. For each choice of normal,
                    // bound the remaining motion over the whole box before picking the best axis.
                    for (int k = 0; k < 3; k++) {
                        double along = turn[k] * relative[0] + turn[3 + k] * relative[1] + turn[6 + k] * relative[2];
                        local[k] = along * along;
                    }
                    for (int k = 0; k < 3; k++) {
                        across[k] = Math.max(across[k], local[(k + 1) % 3] + local[(k + 2) % 3]);
                    }
                }
                most = Math.max(most, squared);
            }
        }
        double speed = Math.sqrt(most);
        return new Sweep(speed, edges ? Math.sqrt(Math.min(across[0], Math.min(across[1], across[2]))) : speed);
    }

    private double speedAt(double[] at, int axis, int time) {
        double[] speed = time == 0 ? start : end;
        int j = (axis + 1) % 3;
        int k = (axis + 2) % 3;
        return speed[axis] + speed[3 + j] * (at[k] - centre[k]) - speed[3 + k] * (at[j] - centre[j]);
    }
}
