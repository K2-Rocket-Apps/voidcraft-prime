package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.CellSection;
import dev.voidcraft.engine.body.EngineBody;

/**
 * Finds every pair of blocks of two bodies that are in each other, at the places the two were given to look with. The
 * pairs come in the cell order of the first body and then of the second one.
 */
final class PairLook {

    /** What to do with a pair. */
    interface Found {

        /**
         * One pair of cells, a of the first body and b of the second.
         *
         * @param dx the middle of block a from the middle of block b, in b's axes, and so on
         * @return false to stop looking
         */
        boolean pair(int ax, int ay, int az, int bx, int by, int bz, double dx, double dy, double dz);
    }

    /** Two blocks must be in each other by more than this to count. */
    private static final double LEAST = 1e-7;

    /** What two blocks must be in each other by along every axis; below zero to find those that are only near. */
    private final double least;
    private final Mover one;
    private final Mover other;
    /** Turns the first body's axes into the second's. */
    final double[] r = new double[9];
    private final double[] offset = new double[3];
    /** Half the size of a block of the first body along the second's axes. */
    private final double[] reach = new double[3];
    private final Found found;
    private boolean stopped;
    /** The box the second body's blocks lie in. The ground has none. */
    private final int[] low = new int[3];
    private final int[] end = new int[3];
    /** The section of the second body a cell was looked for in last. */
    private CellSection last;
    private int lastX = Integer.MIN_VALUE;
    private int lastY;
    private int lastZ;

    private PairLook(Mover one, Mover other, double near, Found found) {
        this.least = LEAST - near;
        this.one = one;
        this.other = other;
        this.found = found;
        Vec.transposedTimes(other.r, one.r, r);
        double gx = one.pivot[0] - other.pivot[0];
        double gy = one.pivot[1] - other.pivot[1];
        double gz = one.pivot[2] - other.pivot[2];
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = other.body == null ? 0 : other.body.low(axis);
            end[axis] = other.body == null ? 0 : other.body.end(axis);
            offset[axis] = other.r[axis] * gx + other.r[3 + axis] * gy + other.r[6 + axis] * gz;
            reach[axis] = 0.5 * (Math.abs(r[3 * axis]) + Math.abs(r[3 * axis + 1]) + Math.abs(r[3 * axis + 2]));
        }
    }

    /** Turns the first body's axes into the second's, at the places they were given to look with. */
    static double[] turn(Mover one, Mover other) {
        double[] r = new double[9];
        Vec.transposedTimes(other.r, one.r, r);
        return r;
    }

    /** Looks at every pair. The ground, if it is one of the two, is the second. */
    static void at(Mover one, Mover other, Found found) {
        at(one, other, 0.0, found);
    }

    /** Looks at every pair, and at those that are no further apart than this. */
    static void at(Mover one, Mover other, double near, Found found) {
        new PairLook(one, other, near, found).sections();
    }

    private void sections() {
        EngineBody body = one.body;
        int[] from = new int[3];
        int[] to = new int[3];
        for (int axis = 0; axis < 3; axis++) {
            from[axis] = body.low(axis) >> 4;
            to[axis] = (body.end(axis) - 1 >> 4) + 1;
        }
        for (int y = from[1]; y < to[1] && !stopped; y++) {
            for (int z = from[2]; z < to[2]; z++) {
                for (int x = from[0]; x < to[0]; x++) {
                    CellSection section = body.section(x, y, z);
                    if (section != null && near(x, y, z)) {
                        cells(section, x << 4, y << 4, z << 4);
                    }
                }
            }
        }
    }

    private double at(int axis, double x, double y, double z) {
        return offset[axis] + r[3 * axis] * x + r[3 * axis + 1] * y + r[3 * axis + 2] * z;
    }

    /** Whether any section of the second body comes near this section of the first. */
    private boolean near(int x, int y, int z) {
        int[] lowest = new int[3];
        int[] highest = new int[3];
        for (int axis = 0; axis < 3; axis++) {
            double middle = at(axis, 16 * x + 8.0, 16 * y + 8.0, 16 * z + 8.0);
            double from = middle - 16.0 * reach[axis] + least;
            double to = middle + 16.0 * reach[axis] - least;
            if (other.body != null) {
                from = Math.max(from, low[axis]);
                to = Math.min(to, end[axis]);
                if (from >= to) {
                    return false;
                }
            }
            lowest[axis] = (int) Math.floor(from) >> 4;
            highest[axis] = (int) Math.floor(to) >> 4;
        }
        for (int sy = lowest[1]; sy <= highest[1]; sy++) {
            for (int sz = lowest[2]; sz <= highest[2]; sz++) {
                for (int sx = lowest[0]; sx <= highest[0]; sx++) {
                    if (other.ground != null ? other.ground.maybe(sx, sy, sz)
                            : other.body.section(sx, sy, sz) != null) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void cells(CellSection section, int x0, int y0, int z0) {
        for (int row = 0; row < 256; row++) {
            int bits = section.solid(row);
            if (bits == 0) {
                continue;
            }
            int y = y0 + (row >> 4);
            int z = z0 + (row & 15);
            double sx = at(0, x0 + 0.5, y + 0.5, z + 0.5);
            double sy = at(1, x0 + 0.5, y + 0.5, z + 0.5);
            double sz = at(2, x0 + 0.5, y + 0.5, z + 0.5);
            while (bits != 0) {
                int bit = Integer.numberOfTrailingZeros(bits);
                bits &= bits - 1;
                cell(x0 + bit, y, z, sx + r[0] * bit, sy + r[3] * bit, sz + r[6] * bit);
                if (stopped) {
                    return;
                }
            }
        }
    }

    private void cell(int x, int y, int z, double cx, double cy, double cz) {
        if (other.body != null && (cx + reach[0] - least <= low[0] || cx - reach[0] + least >= end[0]
                || cy + reach[1] - least <= low[1] || cy - reach[1] + least >= end[1]
                || cz + reach[2] - least <= low[2] || cz - reach[2] + least >= end[2])) {
            return;
        }
        int x0 = (int) Math.floor(cx - reach[0] + least);
        int x1 = (int) Math.floor(cx + reach[0] - least);
        int y0 = (int) Math.floor(cy - reach[1] + least);
        int y1 = (int) Math.floor(cy + reach[1] - least);
        int z0 = (int) Math.floor(cz - reach[2] + least);
        int z1 = (int) Math.floor(cz + reach[2] - least);
        if (other.ground != null) {
            if (!other.ground.maybe(x0 >> 4, y0 >> 4, z0 >> 4) && !other.ground.maybe(x1 >> 4, y0 >> 4, z0 >> 4)
                    && !other.ground.maybe(x0 >> 4, y0 >> 4, z1 >> 4)
                    && !other.ground.maybe(x1 >> 4, y0 >> 4, z1 >> 4)
                    && (y0 >> 4 == y1 >> 4 || !other.ground.maybe(x0 >> 4, y1 >> 4, z0 >> 4)
                    && !other.ground.maybe(x1 >> 4, y1 >> 4, z0 >> 4)
                    && !other.ground.maybe(x0 >> 4, y1 >> 4, z1 >> 4)
                    && !other.ground.maybe(x1 >> 4, y1 >> 4, z1 >> 4))) {
                return;
            }
            other.ground.need(x0, y0, z0, x1, y1, z1);
        }
        for (int by = y0; by <= y1; by++) {
            for (int bz = z0; bz <= z1; bz++) {
                int row = row(x0, x1, by, bz);
                for (int bx = x0; row != 0; bx++, row >>= 1) {
                    if ((row & 1) != 0) {
                        double dx = cx - bx - 0.5;
                        double dy = cy - by - 0.5;
                        double dz = cz - bz - 0.5;
                        if (across(0, dx, dy, dz) && across(1, dx, dy, dz) && across(2, dx, dy, dz)
                                && !found.pair(x, y, z, bx, by, bz, dx, dy, dz)) {
                            stopped = true;
                            return;
                        }
                    }
                }
            }
        }
    }

    /** The blocks of the second body in a few cells beside each other, one bit each. */
    private int row(int x0, int x1, int y, int z) {
        int bits = 0;
        for (int x = x0; x <= x1; x = (x | 15) + 1) {
            CellSection section;
            if (other.ground != null) {
                section = other.ground.section(x >> 4, y >> 4, z >> 4);
            } else {
                if (x >> 4 != lastX || y >> 4 != lastY || z >> 4 != lastZ) {
                    lastX = x >> 4;
                    lastY = y >> 4;
                    lastZ = z >> 4;
                    last = other.body.section(lastX, lastY, lastZ);
                }
                section = last;
            }
            if (section != null) {
                bits |= section.solid((y & 15) << 4 | z & 15) >> (x & 15) << x - x0;
            }
        }
        return bits & (1 << x1 - x0 + 1) - 1;
    }

    /** Whether two blocks reach each other along one axis of the first. */
    private boolean across(int axis, double dx, double dy, double dz) {
        double nx = r[axis];
        double ny = r[3 + axis];
        double nz = r[6 + axis];
        return Math.abs(dx * nx + dy * ny + dz * nz)
                < 0.5 + 0.5 * (Math.abs(nx) + Math.abs(ny) + Math.abs(nz)) - least;
    }
}
