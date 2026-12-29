package dev.voidcraft.adapter.fabric.client.warp;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Which cells of a ship's box space reaches: the open air round her and everything that leads in from it, but no closed
 * room. A block face that looks on such a cell is one that can be seen from outside.
 *
 * <p>Pure; one thread at a time. The box is taken with one empty cell more on every side.
 */
final class HullShell {

    private final int nx;
    private final int ny;
    private final int nz;
    private final BitSet solid;
    private final BitSet open;

    /**
     * @param sx her size along x, blocks
     * @param sy along y
     * @param sz along z
     */
    HullShell(int sx, int sy, int sz) {
        nx = sx + 2;
        ny = sy + 2;
        nz = sz + 2;
        long cells = (long) nx * ny * nz;
        if (sx < 1 || sy < 1 || sz < 1 || cells > MOST_CELLS) {
            throw new IllegalArgumentException("box " + sx + " x " + sy + " x " + sz);
        }
        solid = new BitSet((int) cells);
        open = new BitSet((int) cells);
    }

    /** The biggest box that is gone through, cells. */
    static final long MOST_CELLS = 40_000_000L;

    private int index(int x, int y, int z) {
        return ((z + 1) * ny + y + 1) * nx + x + 1;
    }

    /** Marks a block that fills its cell and hides what is behind it. */
    void block(int x, int y, int z) {
        solid.set(index(x, y, z));
    }

    /** Lets space in from every side, once all the blocks are marked. */
    void flood() {
        open.clear();
        int[] queue = new int[1 << 16];
        int count = 1;
        open.set(0);
        int row = nx;
        int layer = nx * ny;
        int cells = layer * nz;
        while (count > 0) {
            int at = queue[--count];
            if (queue.length < count + 6) {
                queue = Arrays.copyOf(queue, queue.length * 2);
            }
            int x = at % nx;
            int y = at / row % ny;
            count = x > 0 ? into(queue, count, at - 1) : count;
            count = x < nx - 1 ? into(queue, count, at + 1) : count;
            count = y > 0 ? into(queue, count, at - row) : count;
            count = y < ny - 1 ? into(queue, count, at + row) : count;
            count = at >= layer ? into(queue, count, at - layer) : count;
            count = at < cells - layer ? into(queue, count, at + layer) : count;
        }
    }

    private int into(int[] queue, int count, int cell) {
        if (solid.get(cell) || open.get(cell)) {
            return count;
        }
        open.set(cell);
        queue[count] = cell;
        return count + 1;
    }

    /** @return whether space reaches this cell; a cell outside the box is space */
    boolean open(int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x >= nx - 2 || y >= ny - 2 || z >= nz - 2 || open.get(index(x, y, z));
    }

    /** @return whether any side of this cell, or the cell itself, is reached */
    boolean seen(int x, int y, int z) {
        return open(x, y, z) || open(x - 1, y, z) || open(x + 1, y, z) || open(x, y - 1, z) || open(x, y + 1, z)
                || open(x, y, z - 1) || open(x, y, z + 1);
    }
}
