package dev.voidcraft.adapter.fabric.client.warp;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Which cells of a ship's box can be seen from outside, and from which sides. A cell is seen when nothing that fills
 * its cell stands on a straight line from it out of the box, in one of the 26 directions to the cells round it; so a
 * hangar and the room behind a window are seen as far as one can look in, and the decks behind them are not.
 *
 * <p>Letting space flow in through every opening instead reaches nearly every room of a big ship: 15.5 million faces of
 * the USS Cosco, against 1.2 million by sight, with over 99 in 100 of her armour's faces in both.
 *
 * <p>Pure; one thread at a time, of all shells together: {@link #look} goes through one scratch line they share, so a
 * look at a ship of 18 million cells leaves 18 MB less behind it each time. The box is taken with one empty cell more
 * on every side.
 */
final class HullShell {

    /** The sides a cell is looked at from; a face that looks that way can be seen there. */
    static final int EAST = 0;
    static final int WEST = 1;
    static final int UP = 2;
    static final int DOWN = 3;
    static final int SOUTH = 4;
    static final int NORTH = 5;
    private static final int ALL = 63;

    /** The biggest box that is gone through, cells. */
    static final long MOST_CELLS = 40_000_000L;

    private final int nx;
    private final int ny;
    private final int nz;
    /** Which cells hold a block that fills its cell and hides what is behind it. */
    private final BitSet solid;
    /** One bit for each side a cell is seen from. */
    private byte[] sides;
    /** Each look's line out, kept for the next: it is as big as the biggest box looked at. */
    private static byte[] scratch = new byte[0];

    HullShell(int sx, int sy, int sz) {
        this(sx, sy, sz, false);
    }

    /**
     * @param unknown whether every cell of the box starts as a block: what has not been read yet hides what is behind
     *     it, so that a chunk not here yet is no hole in her
     */
    HullShell(int sx, int sy, int sz, boolean unknown) {
        nx = sx + 2;
        ny = sy + 2;
        nz = sz + 2;
        long cells = (long) nx * ny * nz;
        if (sx < 1 || sy < 1 || sz < 1 || cells > MOST_CELLS) {
            throw new IllegalArgumentException("box " + sx + " x " + sy + " x " + sz);
        }
        solid = new BitSet((int) cells);
        sides = new byte[(int) cells];
        if (unknown) {
            for (int z = 1; z < nz - 1; z++) {
                for (int y = 1; y < ny - 1; y++) {
                    int row = (z * ny + y) * nx;
                    solid.set(row + 1, row + nx - 1);
                }
            }
        }
    }

    private int index(int x, int y, int z) {
        return ((z + 1) * ny + y + 1) * nx + x + 1;
    }

    /** @return whether that changed anything; a cell outside the box is left alone */
    boolean set(int x, int y, int z, boolean fills) {
        if (outside(x, y, z)) {
            return false;
        }
        int at = index(x, y, z);
        if (solid.get(at) == fills) {
            return false;
        }
        solid.set(at, fills);
        return true;
    }

    /** Takes over what another box, whose first cell is at (dx, dy, dz) of this one, holds where the two meet. */
    void keep(HullShell other, int dx, int dy, int dz) {
        for (int z = Math.max(0, dz); z < Math.min(nz - 2, dz + other.nz - 2); z++) {
            for (int y = Math.max(0, dy); y < Math.min(ny - 2, dy + other.ny - 2); y++) {
                for (int x = Math.max(0, dx); x < Math.min(nx - 2, dx + other.nx - 2); x++) {
                    solid.set(index(x, y, z), other.solid.get(other.index(x - dx, y - dy, z - dz)));
                }
            }
        }
    }

    /** Looks in from every direction, once the blocks are set. */
    void look() {
        byte[] seen = new byte[nx * ny * nz];
        Arrays.fill(seen, (byte) ALL);
        // -1 a block, 1 a cell with a free line out in the direction looked in now, 0 one without.
        if (scratch.length < seen.length) {
            scratch = new byte[seen.length];
        }
        byte[] line = scratch;
        Arrays.fill(line, 0, seen.length, (byte) 1);
        for (int z = 1; z < nz - 1; z++) {
            for (int y = 1; y < ny - 1; y++) {
                int row = (z * ny + y) * nx;
                Arrays.fill(seen, row + 1, row + nx - 1, (byte) 0);
            }
        }
        for (int at = solid.nextSetBit(0); at >= 0; at = solid.nextSetBit(at + 1)) {
            line[at] = -1;
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx != 0 || dy != 0 || dz != 0) {
                        sweep(line, seen, dx, dy, dz);
                    }
                }
            }
        }
        sides = seen;
    }

    /** One direction: a cell has a free line out when it is no block and the next cell that way has one. */
    private void sweep(byte[] line, byte[] seen, int dx, int dy, int dz) {
        int next = (dz * ny + dy) * nx + dx;
        int bits = (dx > 0 ? 1 << EAST : 0) | (dx < 0 ? 1 << WEST : 0) | (dy > 0 ? 1 << UP : 0)
                | (dy < 0 ? 1 << DOWN : 0) | (dz > 0 ? 1 << SOUTH : 0) | (dz < 0 ? 1 << NORTH : 0);
        // The next cell must have been gone through before this one.
        int way = next > 0 ? -1 : 1;
        for (int i = 1; i < nz - 1; i++) {
            int z = way > 0 ? i : nz - 1 - i;
            for (int j = 1; j < ny - 1; j++) {
                int y = way > 0 ? j : ny - 1 - j;
                int at = (z * ny + y) * nx + (way > 0 ? 1 : nx - 2);
                for (int k = 1; k < nx - 1; k++, at += way) {
                    if (line[at] < 0) {
                        continue;
                    }
                    if (line[at + next] > 0) {
                        line[at] = 1;
                        seen[at] |= (byte) bits;
                    } else {
                        line[at] = 0;
                    }
                }
            }
        }
    }

    /** @return whether this cell is seen from any side; one outside the box is */
    boolean seen(int x, int y, int z) {
        return outside(x, y, z) || sides[index(x, y, z)] != 0;
    }

    /** @return whether this cell is seen from that side; one outside the box is */
    boolean seen(int x, int y, int z, int side) {
        return outside(x, y, z) || (sides[index(x, y, z)] >> side & 1) != 0;
    }

    /** @return whether a face of the block here that looks to that side can be seen */
    boolean shows(int x, int y, int z, int side) {
        return seen(x, y, z, side) || seen(x + (side == EAST ? 1 : side == WEST ? -1 : 0),
                y + (side == UP ? 1 : side == DOWN ? -1 : 0), z + (side == SOUTH ? 1 : side == NORTH ? -1 : 0), side);
    }

    /** @return whether any face of the block here can be seen */
    boolean shows(int x, int y, int z) {
        for (int side = 0; side < 6; side++) {
            if (shows(x, y, z, side)) {
                return true;
            }
        }
        return false;
    }

    /** What was seen at one time. */
    static final class Seen {
        private final byte[] sides;

        private Seen(byte[] sides) {
            this.sides = sides;
        }
    }

    /** Told of a cell, in the box's own numbers. */
    @FunctionalInterface
    interface Cells {
        void cell(int x, int y, int z);
    }

    /** @return what is seen now, to compare with after the next {@link #look}, which leaves it as it is */
    Seen seen() {
        return new Seen(sides);
    }

    /** Names every cell that is not seen from the same sides as it was. */
    void turned(Seen before, Cells each) {
        for (int at = 0; at < sides.length; at++) {
            if (sides[at] != before.sides[at]) {
                each.cell(x(at), y(at), z(at));
            }
        }
    }

    /** The same against another box, whose first cell is at (dx, dy, dz) of this one. */
    void turned(HullShell before, int dx, int dy, int dz, Cells each) {
        for (int z = Math.min(0, dz); z < Math.max(nz - 2, dz + before.nz - 2); z++) {
            for (int y = Math.min(0, dy); y < Math.max(ny - 2, dy + before.ny - 2); y++) {
                for (int x = Math.min(0, dx); x < Math.max(nx - 2, dx + before.nx - 2); x++) {
                    if (sides(x, y, z) != before.sides(x - dx, y - dy, z - dz)) {
                        each.cell(x, y, z);
                    }
                }
            }
        }
    }

    private int sides(int x, int y, int z) {
        return outside(x, y, z) ? ALL : sides[index(x, y, z)];
    }

    private int x(int at) {
        return at % nx - 1;
    }

    private int y(int at) {
        return at / nx % ny - 1;
    }

    private int z(int at) {
        return at / (nx * ny) - 1;
    }

    private boolean outside(int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x >= nx - 2 || y >= ny - 2 || z >= nz - 2;
    }
}
