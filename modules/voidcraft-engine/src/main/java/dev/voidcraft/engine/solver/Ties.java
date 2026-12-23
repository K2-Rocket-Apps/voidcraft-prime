package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;

/** The tow lines and clamps of a group in one part of a step. They are solved together with every contact. */
final class Ties {

    /** Clamps whose points are further apart than this do not reach. */
    private static final double REACH = 1.0;
    /** The share of what is between the points of a clamp that it takes back in one step, and its most speed. */
    private static final double BACK = 0.2;
    private static final double BACK_SPEED = 0.1;

    /** A joint and the two bodies it ties. */
    record Tie(Joint joint, Mover first, Mover second) {

        /** Whether both blocks it is fixed to are there. */
        boolean there() {
            return there(first, joint.first().cell()) && there(second, joint.second().cell());
        }

        private static boolean there(Mover mover, BlockCell cell) {
            return !mover.gone && mover.cells.solid(cell.x(), cell.y(), cell.z());
        }
    }

    /** The numbers in the solve that belong to joints, and the two bodies of each. */
    private record Pull(Tie tie, int number) {
    }

    private final List<Pull> pulls = new ArrayList<>();

    void add(List<Tie> ties, PushSolve solve, double dt) {
        for (Tie tie : ties) {
            if (tie.there()) {
                add(tie, solve, dt);
            }
        }
    }

    private void add(Tie tie, PushSolve solve, double dt) {
        double[] one = placed(tie.first(), tie.joint().first().point());
        double[] two = placed(tie.second(), tie.joint().second().point());
        double[] way = {two[0] - one[0], two[1] - one[1], two[2] - one[2]};
        double far = Math.sqrt(way[0] * way[0] + way[1] * way[1] + way[2] * way[2]);
        double most = tie.joint().strength() * dt;
        if (tie.joint().kind() == Joint.Kind.TOW) {
            if (far >= tie.joint().length() && far > 0.0) {
                patch(tie, solve, one, two, -way[0] / far, -way[1] / far, -way[2] / far, most);
            }
            return;
        }
        if (far > REACH) {
            return;
        }
        // Where the clamp is held upright or down makes no difference; sideways it holds as a block grips.
        double[] r = tie.first().r;
        int up = patch(tie, solve, one, two, r[1], r[4], r[7], most);
        int down = patch(tie, solve, one, two, -r[1], -r[4], -r[7], most);
        solve.mostSlide[up] = most;
        double back = far == 0.0 ? 0.0 : Math.min(BACK / RegionConfig.STEP, BACK_SPEED / far);
        for (int axis = 0; axis < 3; axis++) {
            solve.lead[3 * up + axis] = -back * way[axis];
            solve.lead[3 * down + axis] = -back * way[axis];
        }
    }

    private int patch(Tie tie, PushSolve solve, double[] one, double[] two, double nx, double ny, double nz,
            double most) {
        Mover first = tie.first();
        Mover second = tie.second();
        int number = solve.patch(first.index, second.index, nx, ny, nz, most);
        solve.arm(solve.armOne, number, one[0] - first.centre[0], one[1] - first.centre[1], one[2] - first.centre[2]);
        solve.arm(solve.armTwo, number, two[0] - second.centre[0], two[1] - second.centre[1],
                two[2] - second.centre[2]);
        pulls.add(new Pull(tie, number));
        return number;
    }

    /** Joules the joints took: their newton seconds times how fast their ends moved apart there on average. */
    double work(PushSolve solve) {
        double sum = 0.0;
        for (Pull pull : pulls) {
            int number = pull.number();
            double[] before = solve.apart(number, pull.tie().first().before, pull.tie().second().before);
            double[] after = solve.apart(number, pull.tie().first().after, pull.tie().second().after);
            for (int axis = 0; axis < 3; axis++) {
                sum += 0.5 * (before[axis] + after[axis]) * (solve.push[number] * solve.normal[3 * number + axis]
                        + solve.slide[3 * number + axis]);
            }
        }
        return sum;
    }

    private static double[] placed(Mover mover, ModelPoint point) {
        double[] r = mover.r;
        double[] p = mover.pivot;
        return new double[] {p[0] + r[0] * point.x() + r[1] * point.y() + r[2] * point.z(),
            p[1] + r[3] * point.x() + r[4] * point.y() + r[5] * point.z(),
            p[2] + r[6] * point.x() + r[7] * point.y() + r[8] * point.z()};
    }
}
