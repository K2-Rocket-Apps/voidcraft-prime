package dev.voidcraft.domain.ship.surface;

import dev.voidcraft.domain.ship.SectionMasks;
import dev.voidcraft.model.block.BlockSection;

/**
 * One read section of a hull in the surface index (Issue #661): its occupied cells and the connected pockets of air
 * inside it, each pocket a node of the hull's air graph.
 *
 * <p>A pocket ("component") is a set of air cells connected face to face <em>within</em> the section. Which pockets
 * of neighbouring sections join is recorded once, on the lower section of each pair, as the distinct label pairs that
 * meet across their shared face ({@link #edges}). Joining pockets through those pairs is an exact connected-components
 * computation of the hull's air, decomposed by section: two air cells are connected iff a path joins them, and every
 * path crosses section faces only through such pairs.
 *
 * <p>Immutable once built except for {@link #edges} (rewritten when a neighbour is read again) and {@link #nodeBase}
 * (assigned by the air graph that holds it).
 */
final class SurfaceSection {

    static final int EDGE = BlockSection.EDGE;
    static final int CELLS = BlockSection.CELLS;

    /** Faces, in this order: +x, -x, +y, -y, +z, -z. */
    static final int FACES = 6;

    /** A label meaning "occupied, not air". */
    static final int SOLID = -1;

    /** Occupied cells, or {@code null} when none is. */
    final long[] occupied;
    /** Air pockets in it: 0 when it is solid through, 1 when its air is one pocket. */
    final int components;
    /** Pocket per cell when there are more than one and fewer than 256, else {@code null}. */
    private final byte[] labels8;
    /** Pocket per cell when there are 256 or more, else {@code null}. */
    private final short[] labels16;
    /** Per pocket, a bit per face it has air cells on. */
    final byte[] faceMask;
    /** The occupied cells' bounds within the section, {@code {minX, minY, minZ, maxX, maxY, maxZ}}, or none. */
    final int[] bounds;
    /** Occupied cells. */
    final int occupiedCount;
    /**
     * Distinct pocket pairs meeting the +x, +y and +z neighbour, packed {@code mine << 16 | theirs}; {@code null}
     * while that neighbour is not read.
     */
    final int[][] edges = new int[3][];
    /** This section's first node in the air graph it was last added to. */
    int nodeBase;

    private SurfaceSection(long[] occupied, int components, byte[] labels8, short[] labels16, byte[] faceMask,
            int[] bounds, int occupiedCount) {
        this.occupied = occupied;
        this.components = components;
        this.labels8 = labels8;
        this.labels16 = labels16;
        this.faceMask = faceMask;
        this.bounds = bounds;
        this.occupiedCount = occupiedCount;
    }

    /**
     * Labels a section's air: one bounded flood of at most 4,096 cells.
     *
     * @param section the section, read whole
     * @param scratch a reusable work array of at least 4,096 ints
     * @return its surface section
     */
    static SurfaceSection of(BlockSection section, int[] scratch) {
        long[] occupied = SectionMasks.occupied(section);
        if (occupied == null) {
            return new SurfaceSection(null, 1, null, null, new byte[] {0b111111}, null, 0);
        }
        int occupiedCount = SectionMasks.count(occupied);
        int[] bounds = boundsOf(occupied);
        if (occupiedCount == CELLS) {
            return new SurfaceSection(occupied, 0, null, null, new byte[0], bounds, occupiedCount);
        }
        short[] labels = new short[CELLS];
        java.util.Arrays.fill(labels, (short) SOLID);
        byte[] faces = new byte[64];
        int components = 0;
        for (int start = 0; start < CELLS; start++) {
            if (SectionMasks.get(occupied, start) || labels[start] != SOLID) {
                continue;
            }
            if (components == faces.length) {
                faces = java.util.Arrays.copyOf(faces, faces.length * 2);
            }
            int label = components++;
            int head = 0;
            int tail = 0;
            scratch[tail++] = start;
            labels[start] = (short) label;
            int mask = 0;
            while (head < tail) {
                int cell = scratch[head++];
                int x = cell >>> 8;
                int y = (cell >>> 4) & 15;
                int z = cell & 15;
                mask |= faceBits(x, y, z);
                if (x < 15) {
                    tail = visit(cell + 256, occupied, labels, label, scratch, tail);
                }
                if (x > 0) {
                    tail = visit(cell - 256, occupied, labels, label, scratch, tail);
                }
                if (y < 15) {
                    tail = visit(cell + 16, occupied, labels, label, scratch, tail);
                }
                if (y > 0) {
                    tail = visit(cell - 16, occupied, labels, label, scratch, tail);
                }
                if (z < 15) {
                    tail = visit(cell + 1, occupied, labels, label, scratch, tail);
                }
                if (z > 0) {
                    tail = visit(cell - 1, occupied, labels, label, scratch, tail);
                }
            }
            faces[label] = (byte) mask;
        }
        byte[] faceMask = java.util.Arrays.copyOf(faces, components);
        if (components == 1) {
            return new SurfaceSection(occupied, 1, null, null, faceMask, bounds, occupiedCount);
        }
        if (components < 256) {
            byte[] small = new byte[CELLS];
            for (int i = 0; i < CELLS; i++) {
                small[i] = (byte) labels[i];
            }
            return new SurfaceSection(occupied, components, small, null, faceMask, bounds, occupiedCount);
        }
        return new SurfaceSection(occupied, components, null, labels, faceMask, bounds, occupiedCount);
    }

    private static int visit(int cell, long[] occupied, short[] labels, int label, int[] scratch, int tail) {
        if (labels[cell] == SOLID && !SectionMasks.get(occupied, cell)) {
            labels[cell] = (short) label;
            scratch[tail++] = cell;
        }
        return tail;
    }

    private static int faceBits(int x, int y, int z) {
        int bits = 0;
        if (x == 15) {
            bits |= 1;
        }
        if (x == 0) {
            bits |= 2;
        }
        if (y == 15) {
            bits |= 4;
        }
        if (y == 0) {
            bits |= 8;
        }
        if (z == 15) {
            bits |= 16;
        }
        if (z == 0) {
            bits |= 32;
        }
        return bits;
    }

    private static int[] boundsOf(long[] occupied) {
        int[] b = {16, 16, 16, -1, -1, -1};
        for (int word = 0; word < SectionMasks.WORDS; word++) {
            for (long bits = occupied[word]; bits != 0; bits &= bits - 1) {
                int cell = word * Long.SIZE + Long.numberOfTrailingZeros(bits);
                int x = cell >>> 8;
                int y = (cell >>> 4) & 15;
                int z = cell & 15;
                b[0] = Math.min(b[0], x);
                b[1] = Math.min(b[1], y);
                b[2] = Math.min(b[2], z);
                b[3] = Math.max(b[3], x);
                b[4] = Math.max(b[4], y);
                b[5] = Math.max(b[5], z);
            }
        }
        return b;
    }

    /**
     * @param old the same section as it was read before
     * @return whether this reading only emptied cells of it: nothing became occupied
     */
    boolean openedFrom(SurfaceSection old) {
        if (occupied == null) {
            return true;
        }
        if (old.occupied == null) {
            return false;
        }
        for (int word = 0; word < occupied.length; word++) {
            if ((occupied[word] & ~old.occupied[word]) != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param cell a cell's {@link BlockSection#index}
     * @return whether it is occupied
     */
    boolean isOccupied(int cell) {
        return SectionMasks.get(occupied, cell);
    }

    /**
     * @param cell a cell's {@link BlockSection#index}
     * @return its air pocket, or {@link #SOLID}
     */
    int label(int cell) {
        if (SectionMasks.get(occupied, cell)) {
            return SOLID;
        }
        if (labels8 != null) {
            return labels8[cell] & 0xFF;
        }
        if (labels16 != null) {
            return labels16[cell];
        }
        return 0;
    }

    /**
     * Records the pocket pairs meeting across this section's positive face toward a read neighbour.
     *
     * @param axis 0, 1 or 2 for +x, +y, +z
     * @param neighbour the neighbour on that side
     */
    void join(int axis, SurfaceSection neighbour) {
        if (components == 0 || neighbour.components == 0) {
            edges[axis] = new int[0];
            return;
        }
        if (components == 1 && neighbour.components == 1 && occupied == null && neighbour.occupied == null) {
            edges[axis] = new int[] {0};
            return;
        }
        int[] pairs = new int[8];
        int count = 0;
        int last = Integer.MIN_VALUE;
        for (int u = 0; u < EDGE; u++) {
            for (int v = 0; v < EDGE; v++) {
                int mine;
                int theirs;
                switch (axis) {
                    case 0 -> {
                        mine = BlockSection.index(15, u, v);
                        theirs = BlockSection.index(0, u, v);
                    }
                    case 1 -> {
                        mine = BlockSection.index(u, 15, v);
                        theirs = BlockSection.index(u, 0, v);
                    }
                    default -> {
                        mine = BlockSection.index(u, v, 15);
                        theirs = BlockSection.index(u, v, 0);
                    }
                }
                int a = label(mine);
                int b = neighbour.label(theirs);
                if (a == SOLID || b == SOLID) {
                    continue;
                }
                int pair = a << 16 | b;
                if (pair == last) {
                    continue;
                }
                last = pair;
                if (count == pairs.length) {
                    pairs = java.util.Arrays.copyOf(pairs, count * 2);
                }
                pairs[count++] = pair;
            }
        }
        int[] packed = java.util.Arrays.copyOf(pairs, count);
        java.util.Arrays.sort(packed);
        int distinct = 0;
        for (int i = 0; i < packed.length; i++) {
            if (i == 0 || packed[i] != packed[i - 1]) {
                packed[distinct++] = packed[i];
            }
        }
        edges[axis] = java.util.Arrays.copyOf(packed, distinct);
    }

    /** @return an estimate of the heap it holds, in bytes */
    long bytes() {
        long bytes = 64;
        if (occupied != null) {
            bytes += 16 + 8L * occupied.length;
        }
        if (labels8 != null) {
            bytes += 16 + CELLS;
        }
        if (labels16 != null) {
            bytes += 16 + 2L * CELLS;
        }
        bytes += 16 + faceMask.length + 16 + 4L * 6;
        for (int[] edge : edges) {
            if (edge != null) {
                bytes += 16 + 4L * edge.length;
            }
        }
        return bytes;
    }
}
