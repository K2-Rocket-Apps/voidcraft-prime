package dev.voidcraft.engine.body;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import java.util.Arrays;

/**
 * What every whole plane across a hull weighs, holds and takes to tear, for the three axes. All of it is whole numbers,
 * so it is the same to the last bit whether it was kept while blocks came and went or is added up anew.
 *
 * <p>A layer is all blocks with the same cell number along an axis. A joint is where two blocks share a face, and the
 * weaker of the two decides what it holds. Plane number p lies between the layers p - 1 and p.
 */
public final class HullSums {

    /** How many numbers a layer has: weight, weight times place (x, y, z), and the products xx, yy, zz, xy, yz, xz. */
    public static final int LAYER = 10;
    /** How many numbers the joints of a plane have. */
    public static final int PLANE = 8;
    /** Newtons against pull, and that times the place along the next axis and the one after, and their squares. */
    public static final int PULL = 0;
    public static final int PULL_U = 1;
    public static final int PULL_V = 2;
    public static final int PULL_UU = 3;
    public static final int PULL_VV = 4;
    /** Newtons against shear, joules to tear, and how many joints there are. */
    public static final int SHEAR = 5;
    public static final int TEAR = 6;
    public static final int JOINTS = 7;
    /** A part of a ship has to have one in so many of the weight she had when she was whole, or it is no half of her. */
    private static final int PARTS = 4;
    /** One kilogram in the units the weights are kept in. */
    public static final double KILOGRAM = 16.0;
    /** One newton against pull in the units it is kept in: times squares of places it has to stay a whole number. */
    public static final double NEWTON = 1.0 / 256.0;

    private final int[] low = new int[3];
    private final int[] end = new int[3];
    /** For each axis, layer after layer from the lowest. */
    private final long[][] layers = new long[3][];
    /** For each axis, plane after plane, from the one below the lowest layer. */
    private final long[][] planes = new long[3][];
    /** What a block of each row of the table has. */
    private final long[] weight;
    private final long[] pull;
    private final long[] shear;
    private final long[] tear;
    /** The body that may write to them. */
    Object owner;

    /** Adds all of it up anew. */
    HullSums(EngineBody body) {
        MaterialTable table = body.table();
        int rows = table.rows().size() + 1;
        weight = new long[rows];
        pull = new long[rows];
        shear = new long[rows];
        tear = new long[rows];
        for (int number = 1; number < rows; number++) {
            MaterialRow row = table.row(number);
            weight[number] = Math.round(row.kilograms() * KILOGRAM);
            pull[number] = Math.round(row.staticStrength() * NEWTON);
            shear[number] = Math.round(row.shearStrength());
            tear[number] = Math.round(row.tearWork());
        }
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = body.low(axis);
            end[axis] = body.end(axis);
            layers[axis] = new long[(end[axis] - low[axis]) * LAYER];
            planes[axis] = new long[(end[axis] - low[axis] + 1) * PLANE];
        }
        body.forEachCell((x, y, z, material) -> {
            weigh(x, y, z, weight[material]);
            join(0, x, y, z, material, body.materialAt(x + 1, y, z), 1);
            join(1, x, y, z, material, body.materialAt(x, y + 1, z), 1);
            join(2, x, y, z, material, body.materialAt(x, y, z + 1), 1);
        });
    }

    private HullSums(HullSums from) {
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = from.low[axis];
            end[axis] = from.end[axis];
            layers[axis] = from.layers[axis].clone();
            planes[axis] = from.planes[axis].clone();
        }
        weight = from.weight;
        pull = from.pull;
        shear = from.shear;
        tear = from.tear;
    }

    HullSums copy() {
        return new HullSums(this);
    }

    /** Whether a cell lies where these sums have a layer for it. */
    boolean has(int x, int y, int z) {
        return x >= low[0] && x < end[0] && y >= low[1] && y < end[1] && z >= low[2] && z < end[2];
    }

    /** Counts a block that came (1) or went (-1). The blocks beside it are those the body has without it. */
    void count(EngineBody body, int x, int y, int z, int material, int sign) {
        weigh(x, y, z, sign * weight[material]);
        join(0, x, y, z, material, body.materialAt(x + 1, y, z), sign);
        join(0, x - 1, y, z, material, body.materialAt(x - 1, y, z), sign);
        join(1, x, y, z, material, body.materialAt(x, y + 1, z), sign);
        join(1, x, y - 1, z, material, body.materialAt(x, y - 1, z), sign);
        join(2, x, y, z, material, body.materialAt(x, y, z + 1), sign);
        join(2, x, y, z - 1, material, body.materialAt(x, y, z - 1), sign);
    }

    private void weigh(int x, int y, int z, long much) {
        long dx = 2L * x + 1;
        long dy = 2L * y + 1;
        long dz = 2L * z + 1;
        long mx = much * dx;
        long my = much * dy;
        long mz = much * dz;
        weigh(layers[0], (x - low[0]) * LAYER, much, mx, my, mz, dx, dy, dz);
        weigh(layers[1], (y - low[1]) * LAYER, much, mx, my, mz, dx, dy, dz);
        weigh(layers[2], (z - low[2]) * LAYER, much, mx, my, mz, dx, dy, dz);
    }

    private static void weigh(long[] to, int at, long much, long mx, long my, long mz, long dx, long dy, long dz) {
        to[at] += much;
        to[at + 1] += mx;
        to[at + 2] += my;
        to[at + 3] += mz;
        to[at + 4] += mx * dx;
        to[at + 5] += my * dy;
        to[at + 6] += mz * dz;
        to[at + 7] += mx * dy;
        to[at + 8] += my * dz;
        to[at + 9] += mx * dz;
    }

    /** The joint between a cell and the next one along an axis. */
    private void join(int axis, int x, int y, int z, int one, int other, int sign) {
        if (other == 0) {
            return;
        }
        long[] to = planes[axis];
        int at = ((axis == 0 ? x : axis == 1 ? y : z) + 1 - low[axis]) * PLANE;
        long u = 2L * (axis == 0 ? y : axis == 1 ? z : x) + 1;
        long v = 2L * (axis == 0 ? z : axis == 1 ? x : y) + 1;
        long most = sign * Math.min(pull[one], pull[other]);
        to[at + PULL] += most;
        to[at + PULL_U] += most * u;
        to[at + PULL_V] += most * v;
        to[at + PULL_UU] += most * u * u;
        to[at + PULL_VV] += most * v * v;
        to[at + SHEAR] += sign * Math.min(shear[one], shear[other]);
        to[at + TEAR] += sign * Math.min(tear[one], tear[other]);
        to[at + JOINTS] += sign;
    }

    /** One number of the layer with this cell number. Weights are in {@link #KILOGRAM}s, places are doubled. */
    public long layer(int axis, int layer, int number) {
        return layer < low[axis] || layer >= end[axis] ? 0 : layers[axis][(layer - low[axis]) * LAYER + number];
    }

    /** One number of the plane below the layer with this cell number. Places are doubled. */
    public long plane(int axis, int plane, int number) {
        return plane < low[axis] || plane > end[axis] ? 0 : planes[axis][(plane - low[axis]) * PLANE + number];
    }

    /** Whether a part with this weight is half a ship, and no splinter of one that weighed so much. */
    public static boolean half(long part, long whole) {
        return PARTS * part >= whole;
    }

    /**
     * What it takes to tear the weakest plane that has half a ship on both sides, in joules. It is infinite when there
     * is none.
     */
    double weakest(long whole) {
        long all = 0;
        for (int layer = low[0]; layer < end[0]; layer++) {
            all += layer(0, layer, 0);
        }
        double least = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            long below = 0;
            for (int plane = low[axis] + 1; plane < end[axis]; plane++) {
                below += layer(axis, plane - 1, 0);
                if (half(below, whole) && half(all - below, whole) && plane(axis, plane, JOINTS) > 0) {
                    least = Math.min(least, plane(axis, plane, TEAR));
                }
            }
        }
        return least;
    }

    /** Whether both say the same of every plane and layer; layers without a block make no difference. */
    @Override
    public boolean equals(Object other) {
        if (!(other instanceof HullSums sums)) {
            return false;
        }
        for (int axis = 0; axis < 3; axis++) {
            for (int at = Math.min(low[axis], sums.low[axis]); at <= Math.max(end[axis], sums.end[axis]); at++) {
                for (int number = 0; number < LAYER; number++) {
                    if (layer(axis, at, number) != sums.layer(axis, at, number)
                            || number < PLANE && plane(axis, at, number) != sums.plane(axis, at, number)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        long all = 0;
        for (long[] axis : layers) {
            all += Arrays.stream(axis).sum();
        }
        return Long.hashCode(all);
    }
}
