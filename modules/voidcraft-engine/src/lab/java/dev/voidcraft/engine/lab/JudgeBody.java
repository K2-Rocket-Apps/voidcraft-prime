package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellVisitor;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The judge's own copy of one body. It is kept up to date from the list of changes only, so that it is a check on what
 * the engine says and not a copy of what the engine thinks.
 */
final class JudgeBody {

    final String label;
    final boolean fixed;
    final MaterialTable table;
    final int x0;
    final int y0;
    final int z0;
    final int nx;
    final int ny;
    final int nz;
    private final short[] rows;
    private final boolean[] touches;
    final Map<BlockCell, CellDepth> depths = new HashMap<>();
    final Map<BlockCell, Double> wear = new HashMap<>();
    /** The two ends of every row of cells along x, as it was at the start: enough to see how far it reaches. */
    private final int[] ends;
    /** Weight; weight times place; and weight times the products of places: xx, yy, zz, xy, yz, xz. */
    private final double[] sums = new double[10];
    int count;
    BodyMotion motion;
    long changed;

    /** Anything that can show its cells again and again. */
    @FunctionalInterface
    interface Cells {

        void show(CellVisitor visitor);
    }

    JudgeBody(String label, boolean fixed, MaterialTable table, Cells cells, BodyMotion motion) {
        this(label, fixed, table, cells, motion, null);
    }

    /** @param from the body it broke off, or null: a part reaches as far as the whole ship did at the start */
    JudgeBody(String label, boolean fixed, MaterialTable table, Cells cells, BodyMotion motion, JudgeBody from) {
        this.label = label;
        this.fixed = fixed;
        this.table = table;
        this.motion = motion;
        this.touches = new boolean[table.rows().size() + 1];
        for (int row = 1; row < touches.length; row++) {
            touches[row] = table.row(row).touches();
        }
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        cells.show((x, y, z, row) -> {
            int[] at = {x, y, z};
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], at[axis]);
                high[axis] = Math.max(high[axis], at[axis]);
            }
        });
        x0 = low[0];
        y0 = low[1];
        z0 = low[2];
        nx = high[0] - x0 + 1;
        ny = high[1] - y0 + 1;
        nz = high[2] - z0 + 1;
        rows = new short[nx * ny * nz];
        cells.show(this::put);
        ends = from == null ? rowEnds() : from.ends;
    }

    private int index(int x, int y, int z) {
        return ((y - y0) * nz + z - z0) * nx + x - x0;
    }

    int row(int x, int y, int z) {
        if (x < x0 || y < y0 || z < z0 || x >= x0 + nx || y >= y0 + ny || z >= z0 + nz) {
            return 0;
        }
        return rows[index(x, y, z)];
    }

    /** Whether there is a block here that can touch another. */
    boolean solid(int x, int y, int z) {
        int row = row(x, y, z);
        return row != 0 && touches[row];
    }

    /** Puts a block in; false when it lies outside the box the body started with, or on another block. */
    boolean put(int x, int y, int z, int row) {
        if (x < x0 || y < y0 || z < z0 || x >= x0 + nx || y >= y0 + ny || z >= z0 + nz || row(x, y, z) != 0) {
            return false;
        }
        rows[index(x, y, z)] = (short) row;
        weigh(x, y, z, table.row(row).kilograms());
        count++;
        changed++;
        return true;
    }

    /** Takes a block out and says which it was, or null when there was none. */
    MaterialRow take(BlockCell cell) {
        int row = row(cell.x(), cell.y(), cell.z());
        if (row == 0) {
            return null;
        }
        rows[index(cell.x(), cell.y(), cell.z())] = 0;
        weigh(cell.x(), cell.y(), cell.z(), -table.row(row).kilograms());
        count--;
        depths.remove(cell);
        wear.remove(cell);
        changed++;
        return table.row(row);
    }

    private void weigh(int cellX, int cellY, int cellZ, double kg) {
        double x = cellX + 0.5;
        double y = cellY + 0.5;
        double z = cellZ + 0.5;
        double[] of = {1, x, y, z, x * x, y * y, z * z, x * y, y * z, x * z};
        for (int index = 0; index < of.length; index++) {
            sums[index] += kg * of[index];
        }
    }

    double kilograms() {
        return sums[0];
    }

    private int[] rowEnds() {
        List<Integer> found = new ArrayList<>();
        for (int y = y0; y < y0 + ny; y++) {
            for (int z = z0; z < z0 + nz; z++) {
                int first = Integer.MAX_VALUE;
                int last = Integer.MIN_VALUE;
                for (int x = x0; x < x0 + nx; x++) {
                    if (solid(x, y, z)) {
                        first = Math.min(first, x);
                        last = x;
                    }
                }
                if (first != Integer.MAX_VALUE) {
                    found.addAll(List.of(first, last, y, z));
                }
            }
        }
        return found.stream().mapToInt(Integer::intValue).toArray();
    }

    /** How far the body as it was at the start reaches along a direction, from where it is now. */
    double reach(WorldVector direction) {
        double[] r = Turn.matrix(motion.rotation());
        double ax = r[0] * direction.x() + r[3] * direction.y() + r[6] * direction.z();
        double ay = r[1] * direction.x() + r[4] * direction.y() + r[7] * direction.z();
        double az = r[2] * direction.x() + r[5] * direction.y() + r[8] * direction.z();
        double best = Double.NEGATIVE_INFINITY;
        for (int at = 0; at < ends.length; at += 4) {
            double x = ax >= 0 ? ends[at + 1] + 1 : ends[at];
            double y = ay >= 0 ? ends[at + 2] + 1 : ends[at + 2];
            double z = az >= 0 ? ends[at + 3] + 1 : ends[at + 3];
            best = Math.max(best, ax * x + ay * y + az * z);
        }
        return best + motion.pivot().minus(WorldPoint.ORIGIN).dot(direction);
    }

    /** Weight, centre of mass and inertia about it, of the cells that are left. */
    Bulk bulk() {
        double m = sums[0];
        double x = sums[1] / m;
        double y = sums[2] / m;
        double z = sums[3] / m;
        double xx = sums[4] - m * x * x;
        double yy = sums[5] - m * y * y;
        double zz = sums[6] - m * z * z;
        double own = m / 6.0;
        return new Bulk(m, new ModelPoint(x, y, z), new double[] {yy + zz + own, xx + zz + own, xx + yy + own,
            m * x * y - sums[7], m * y * z - sums[8], m * x * z - sums[9]});
    }

    /** Where her centre of mass is now. */
    WorldPoint middle() {
        return motion.toRegion(bulk().centre());
    }

    /** Weight, centre and the six numbers of the inertia: xx, yy, zz, xy, yz, xz. */
    record Bulk(double kilograms, ModelPoint centre, double[] inertia) {

        /** Joules of motion at this speed and spin. */
        double energy(BodyMotion motion) {
            double[] r = Turn.matrix(motion.rotation());
            WorldVector s = motion.spin();
            double x = r[0] * s.x() + r[3] * s.y() + r[6] * s.z();
            double y = r[1] * s.x() + r[4] * s.y() + r[7] * s.z();
            double z = r[2] * s.x() + r[5] * s.y() + r[8] * s.z();
            double turning = inertia[0] * x * x + inertia[1] * y * y + inertia[2] * z * z
                    + 2.0 * (inertia[3] * x * y + inertia[4] * y * z + inertia[5] * x * z);
            return 0.5 * (kilograms * motion.velocity().dot(motion.velocity()) + turning);
        }
    }
}
