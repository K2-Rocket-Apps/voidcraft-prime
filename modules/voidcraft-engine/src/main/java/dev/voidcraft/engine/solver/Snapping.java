package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.body.HullSums;
import dev.voidcraft.engine.body.Overload;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;

/**
 * Decides whether a hull breaks across a whole plane of joints, along one of her three axes. She does when a hit can
 * pay for it and the two sides of the plane really come apart:
 * <ul>
 * <li>What is left of the hit is at least what it takes to tear every joint of the plane.
 * <li>While the pushes of the crash load the plane with more than it holds, what it can not pass on adds up; while
 * they load it with less, that goes down again. It breaks when that push and twist would move the two sides against
 * each other with at least the same work.
 * </ul>
 *
 * <p>Only pushes that take closing speed away count, so weight and engines never break a ship, however long they last.
 * Pressing two sides together does not part them and does not count either. Both sides have to have at least a quarter
 * of the weight the ship had when she was whole; smaller parts are left to the rules that crush and tear blocks.
 *
 * <p>All of it is worked out in the axes of the hull, from her cell (0, 0, 0). Ten numbers stand for a part of her:
 * weight, weight times place (x, y, z), and the products xx, yy, zz, xy, yz and xz of it.
 */
final class Snapping {

    /**
     * A full section bends for good when it is pulled and pressed with a quarter of its strength times its height. That
     * is so much of the root of its strength times the second moment of it.
     */
    private static final double BEND = Math.sqrt(0.75);
    /**
     * A plane goes before one that comes earlier only when it has more by a millionth. Two planes that are the same but
     * for rounding would break by chance otherwise, and another one after the crash was turned.
     */
    private static final double MORE = 1.0 + 1e-6;

    private final EngineBody body;
    private final HullSums sums;
    /** How much more than the tear work of its joints a plane needs. */
    private final double factor;
    private final double[] all;
    private final List<Carried> carried = new ArrayList<>();

    /** A load she carries, and the block it goes with. */
    private record Carried(BlockCell cell, double[] numbers) {
    }

    /** A plane that breaks, and the joules that takes. */
    record Cut(int axis, int plane, double joules) {
    }

    /** One plane that leaves half a ship on both sides and that a hit can pay for. */
    private static final class Section {

        int axis;
        int plane;
        double need;
        double[] low;
        double[] high;
        /** What it holds: newtons of pull and shear, newton metres of bending about the next two axes and of twist. */
        double pull;
        double shear;
        double bendU;
        double bendV;
        double twist;
        /** The middle of its strength. */
        final double[] middle = new double[3];
    }

    Snapping(EngineBody body, double factor) {
        this.body = body;
        this.sums = body.hull();
        this.factor = factor;
        for (CarriedLoad load : body.loads()) {
            carried.add(new Carried(body.nearest(load.centre()), numbers(load)));
        }
        long[] cells = new long[HullSums.LAYER];
        for (int layer = body.low(0); layer < body.end(0); layer++) {
            add(cells, 0, layer);
        }
        this.all = numbers(cells);
        carried.forEach(load -> add(all, load.numbers()));
    }

    /**
     * What the planes could not pass on, after another while.
     *
     * @param pushes place, impulse and optional block coordinates, three numbers each in her axes
     * @param time   in which they pushed, in seconds; in no time at all a plane passes on nothing
     * @param hit    what is left of the hit, in joules; planes it can not pay for are forgotten
     */
    List<Overload> pass(List<double[]> pushes, double time, double hit) {
        double[] sum = new double[6];
        double[][][] at = new double[3][][];
        for (int axis = 0; axis < 3; axis++) {
            at[axis] = new double[body.end(axis) - body.low(axis)][];
        }
        for (double[] one : pushes) {
            double[] push = {one[3], one[4], one[5]};
            double[] twist = cross(one, push);
            for (int axis = 0; axis < 3; axis++) {
                // A patch knows the cell it struck. Its line of action can be on the far
                // face or even beyond it. Only a free load needs its layer inferred.
                int cell = one.length == 9 ? (int) one[6 + axis] : (int) Math.floor(one[axis]);
                int layer = Math.max(0, Math.min(at[axis].length - 1, cell - body.low(axis)));
                if (at[axis][layer] == null) {
                    at[axis][layer] = new double[6];
                }
                add(at[axis][layer], push, twist);
            }
            add(sum, push, twist);
        }
        // All of her gets faster as one stiff body.
        double[] centre = {all[1] / all[0], all[2] / all[0], all[3] / all[0]};
        double[] lever = cross(centre, sum);
        double[] spin = times(Vec.inverse(inertia(all)),
                new double[] {sum[3] - lever[0], sum[4] - lever[1], sum[5] - lever[2]});
        double[] back = cross(spin, centre);
        double[] speed = {sum[0] / all[0] - back[0], sum[1] / all[0] - back[1], sum[2] / all[0] - back[2]};
        List<Overload> next = new ArrayList<>();
        Before before = new Before(body.overloads());
        double[] pushed = new double[6];
        int[] reached = {-1, 0};
        each(hit, section -> {
            if (reached[0] != section.axis) {
                reached[0] = section.axis;
                reached[1] = 0;
                Arrays.fill(pushed, 0.0);
            }
            for (; reached[1] < section.plane - body.low(section.axis); reached[1]++) {
                double[] more = at[section.axis][reached[1]];
                if (more != null) {
                    add(pushed, more);
                }
            }
            Overload over = pass(section, before.of(section), pushed, speed, spin, time);
            if (over != null) {
                next.add(over);
            }
        });
        return next;
    }

    /**
     * What one plane has to pass on, and what it can not.
     *
     * @param pushed the pushes on the side of the lower layers, and their twist about cell (0, 0, 0)
     * @param speed  what all of her gets faster there, and by what her spin changes
     */
    private static Overload pass(Section section, Overload old, double[] pushed, double[] speed, double[] spin,
            double time) {
        // The other side gives the lower one what that needs to go on with her, and does not get from the pushes.
        double[] low = section.low;
        double[] first = {low[1], low[2], low[3]};
        double[] push = cross(spin, first);
        double[] twist = cross(first, speed);
        double squares = low[4] + low[5] + low[6];
        twist[0] += spin[0] * squares - (low[4] * spin[0] + low[7] * spin[1] + low[9] * spin[2]);
        twist[1] += spin[1] * squares - (low[7] * spin[0] + low[5] * spin[1] + low[8] * spin[2]);
        twist[2] += spin[2] * squares - (low[9] * spin[0] + low[8] * spin[1] + low[6] * spin[2]);
        for (int q = 0; q < 3; q++) {
            push[q] += low[0] * speed[q] - pushed[q];
        }
        double[] about = cross(section.middle, push);
        for (int q = 0; q < 3; q++) {
            twist[q] -= pushed[3 + q] + about[q];
        }
        int axis = section.axis;
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        // So long the plane would have to hold with all it has. When it is pressed together that parts nothing.
        double takes = Math.max(0.0, push[axis]) / section.pull
                + Math.sqrt(push[u] * push[u] + push[v] * push[v]) / section.shear
                + Math.abs(twist[u]) / section.bendU + Math.abs(twist[v]) / section.bendV
                + Math.abs(twist[axis]) / section.twist;
        if (takes > time) {
            double over = 1.0 - time / takes;
            double[] pushes = old == null ? new double[3] : numbers(old.push());
            double[] twists = old == null ? new double[3] : numbers(old.twist());
            for (int q = 0; q < 3; q++) {
                pushes[q] += over * push[q];
                twists[q] += over * twist[q];
            }
            pushes[axis] = Math.max(0.0, pushes[axis]);
            return new Overload(axis, section.plane, new ModelVector(pushes[0], pushes[1], pushes[2]),
                    new ModelVector(twists[0], twists[1], twists[2]));
        }
        if (old == null) {
            return null;
        }
        // In the time that is left it passes on what has added up.
        double straight = less(old.push().length(), (time - takes) * Math.min(section.pull, section.shear));
        double turning = less(old.twist().length(), (time - takes) * Math.min(section.bendU, section.bendV));
        return straight == 0.0 && turning == 0.0 ? null
                : new Overload(axis, section.plane, old.push().scaled(straight), old.twist().scaled(turning));
    }

    /** The share of something that is left when so much of it is gone. */
    private static double less(double much, double gone) {
        return much > gone ? 1.0 - gone / much : 0.0;
    }

    /** What the planes could not pass on before, for one that goes through them in order. */
    private static final class Before {

        private final Iterator<Overload> rest;
        private Overload next;

        Before(List<Overload> overloads) {
            this.rest = overloads.iterator();
            step();
        }

        private void step() {
            next = rest.hasNext() ? rest.next() : null;
        }

        Overload of(Section section) {
            while (next != null && (next.axis() < section.axis
                    || next.axis() == section.axis && next.plane() < section.plane)) {
                step();
            }
            return next != null && next.axis() == section.axis && next.plane() == section.plane ? next : null;
        }
    }

    /** The plane that breaks now, or null. Of several it is the one that has most beyond what it takes. */
    Cut weakest(double hit) {
        if (body.overloads().isEmpty()) {
            return null;
        }
        Before before = new Before(body.overloads());
        Cut[] best = new Cut[1];
        double[] most = {1.0};
        each(hit, section -> {
            Overload over = before.of(section);
            if (over == null) {
                return;
            }
            double score = Math.min(hit, motion(section, over)) / section.need;
            if (score >= (best[0] == null ? most[0] : most[0] * MORE)) {
                most[0] = score;
                best[0] = new Cut(section.axis, section.plane, section.need);
            }
        });
        return best[0];
    }

    /** Goes through all planes that a hit can pay for and that leave half a ship on both sides. */
    private void each(double hit, Consumer<Section> told) {
        long whole = Math.round(body.whole() * HullSums.KILOGRAM);
        for (int axis = 0; axis < 3; axis++) {
            long[] below = new long[HullSums.LAYER];
            long rest = 0;
            for (int layer = body.low(axis); layer < body.end(axis); layer++) {
                rest += sums.layer(axis, layer, 0);
            }
            for (int plane = body.low(axis) + 1; plane < body.end(axis); plane++) {
                add(below, axis, plane - 1);
                rest -= sums.layer(axis, plane - 1, 0);
                double need = factor * sums.plane(axis, plane, HullSums.TEAR);
                if (HullSums.half(below[0], whole) && HullSums.half(rest, whole) && hit >= need
                        && sums.plane(axis, plane, HullSums.PULL) > 0 && sums.plane(axis, plane, HullSums.SHEAR) > 0
                        && need > 0.0) {
                    told.accept(section(axis, plane, need, below));
                }
            }
        }
    }

    private Section section(int axis, int plane, double need, long[] below) {
        Section section = new Section();
        section.axis = axis;
        section.plane = plane;
        section.need = need;
        section.low = numbers(below);
        for (Carried load : carried) {
            BlockCell cell = load.cell();
            if ((axis == 0 ? cell.x() : axis == 1 ? cell.y() : cell.z()) < plane) {
                add(section.low, load.numbers());
            }
        }
        section.high = new double[HullSums.LAYER];
        for (int q = 0; q < HullSums.LAYER; q++) {
            section.high[q] = all[q] - section.low[q];
        }
        double pull = sums.plane(axis, plane, HullSums.PULL) / HullSums.NEWTON;
        double u = sums.plane(axis, plane, HullSums.PULL_U) / HullSums.NEWTON / 2.0 / pull;
        double v = sums.plane(axis, plane, HullSums.PULL_V) / HullSums.NEWTON / 2.0 / pull;
        // The strength of a joint is spread over its square metre.
        double overU = Math.max(0.0, sums.plane(axis, plane, HullSums.PULL_UU) / HullSums.NEWTON / 4.0
                - pull * u * u) + pull / 12.0;
        double overV = Math.max(0.0, sums.plane(axis, plane, HullSums.PULL_VV) / HullSums.NEWTON / 4.0
                - pull * v * v) + pull / 12.0;
        section.pull = pull;
        section.shear = sums.plane(axis, plane, HullSums.SHEAR);
        section.bendU = BEND * Math.sqrt(pull * overV);
        section.bendV = BEND * Math.sqrt(pull * overU);
        section.twist = section.shear / pull * BEND * Math.sqrt(pull * (overU + overV));
        section.middle[axis] = plane;
        section.middle[(axis + 1) % 3] = u;
        section.middle[(axis + 2) % 3] = v;
        return section;
    }

    /** Joules in the motion of the two sides when each gets that push and twist where the plane is. */
    private static double motion(Section section, Overload load) {
        double[] push = numbers(load.push());
        double[] twist = numbers(load.twist());
        return motion(section.low, section.middle, push, twist) + motion(section.high, section.middle, push, twist);
    }

    private static double motion(double[] part, double[] middle, double[] push, double[] twist) {
        double[] arm = {middle[0] - part[1] / part[0], middle[1] - part[2] / part[0], middle[2] - part[3] / part[0]};
        double[] turning = cross(arm, push);
        add(turning, twist);
        double[] spin = times(Vec.inverse(inertia(part)), turning);
        return 0.5 * (push[0] * push[0] + push[1] * push[1] + push[2] * push[2]) / part[0]
                + 0.5 * (spin[0] * turning[0] + spin[1] * turning[1] + spin[2] * turning[2]);
    }

    private void add(long[] to, int axis, int layer) {
        for (int q = 0; q < HullSums.LAYER; q++) {
            to[q] += sums.layer(axis, layer, q);
        }
    }

    private static void add(double[] to, double[] push, double[] twist) {
        for (int q = 0; q < 3; q++) {
            to[q] += push[q];
            to[3 + q] += twist[q];
        }
    }

    private static void add(double[] to, double[] more) {
        for (int q = 0; q < more.length; q++) {
            to[q] += more[q];
        }
    }

    /** Whole numbers of cells in kilograms and metres. Each block is a cube and not a point. */
    private static double[] numbers(long[] cells) {
        double[] part = new double[HullSums.LAYER];
        part[0] = cells[0] / HullSums.KILOGRAM;
        for (int q = 1; q < HullSums.LAYER; q++) {
            part[q] = cells[q] / HullSums.KILOGRAM / (q < 4 ? 2.0 : 4.0) + (q > 3 && q < 7 ? part[0] / 12.0 : 0.0);
        }
        return part;
    }

    private static double[] numbers(CarriedLoad load) {
        double m = load.kilograms();
        double x = load.centre().x();
        double y = load.centre().y();
        double z = load.centre().z();
        InertiaTensor own = load.inertia();
        return new double[] {m, m * x, m * y, m * z, m * x * x + 0.5 * (own.iyy() + own.izz() - own.ixx()),
            m * y * y + 0.5 * (own.ixx() + own.izz() - own.iyy()),
            m * z * z + 0.5 * (own.ixx() + own.iyy() - own.izz()),
            m * x * y - own.ixy(), m * y * z - own.iyz(), m * x * z - own.ixz()};
    }

    private static double[] numbers(ModelVector way) {
        return new double[] {way.x(), way.y(), way.z()};
    }

    /** How hard a part is to turn about its own centre. */
    private static double[] inertia(double[] part) {
        double m = part[0];
        double x = part[1] / m;
        double y = part[2] / m;
        double z = part[3] / m;
        double xx = part[4] - m * x * x;
        double yy = part[5] - m * y * y;
        double zz = part[6] - m * z * z;
        double xy = part[7] - m * x * y;
        double yz = part[8] - m * y * z;
        double xz = part[9] - m * x * z;
        return new double[] {yy + zz, -xy, -xz, -xy, xx + zz, -yz, -xz, -yz, xx + yy};
    }

    private static double[] times(double[] m, double[] v) {
        return new double[] {m[0] * v[0] + m[1] * v[1] + m[2] * v[2], m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
            m[6] * v[0] + m[7] * v[1] + m[8] * v[2]};
    }

    /** The first three numbers of each. */
    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }
}
