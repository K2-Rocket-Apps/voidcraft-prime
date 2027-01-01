package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A hull's colours over a grid of whole-block cells, folded one section at a time (Issue #999). A cell is
 * {@code ceil(longest / 128)} blocks on a side, so the grid is at most {@value FarHullLevel#MAX_SIZE} cells a side.
 * Each cell holds a colour's index (0 empty, else 1 to 255 while folding and 1 to 63 once sealed) and a 16-bit sample
 * key: 3 bytes a cell, 6,291,456 bytes at the most.
 *
 * <p><b>A cell's colour is a sample of its blocks.</b> Every block has a fixed key, a hash of its ship-local position
 * ({@link #key}); a cell takes the colour of its block with the least key (ties to the higher colour value). So a cell
 * is lit with a chance equal to the lit share of its solid blocks, decided by where the blocks are and nothing else:
 * the same blocks give the same cell whatever order their sections arrive in, on every scan, and a changed block can
 * change only the cell it stands in. A cell wholly of glowing blocks is always lit; one window among sixteen blocks
 * lights its cell one time in sixteen. (The live run of 2026-12-28 drew the Cosco all window-blue when a lit block
 * won its whole cell.)
 *
 * <p><b>The palette.</b> While folding, a grid keeps every colour exactly, up to {@value #HELD}. When sealed, a hull of
 * at most {@value FarHullLevel#MAX_PALETTE} colours keeps them all, numbered in order of value, so the palette does not
 * follow arrival order either. One of more (the blocks' textures give 832 colours, and the Cosco alone uses 63) has
 * the two nearest colours of her blocks shared, again and again, until she fits: each pair becomes the mean of its
 * blocks, weighted by how many there are, and lit colours share only with lit ones and plain with plain, so a window
 * is never drawn dark nor a plate as a lamp. That too depends on her blocks and not their order. Only past
 * {@value #HELD} colours is a new one folded as it comes into the nearest held one of its own light, which depends on
 * which came first; the last place is kept for the light no held colour has yet.
 *
 * <p>Not thread-safe: one scan owns one, and hands it whole to the mesher when the scan is done, after which nothing
 * writes it again ({@link #seal}).
 */
public final class FarHullGrid {

    private final BlockRegion extent;
    private final int cellBlocks;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final byte[] cells;
    private final char[] keys;
    /** How many colours a grid keeps exactly while folding: all a cell's byte can name. */
    static final int HELD = 255;

    private final int[] palette = new int[HELD + 1];
    /** Solid blocks of each held colour: how much of her each is, when two are shared. */
    private final long[] blocksOf = new long[HELD + 1];
    private int colours;
    private final Map<Integer, Integer> indexOf = new HashMap<>();
    private final Map<BlockTypeId, Integer> byType = new HashMap<>();
    private final FarHullPalette tints;
    private boolean sealed;
    private long solidBlocks;

    /**
     * @param extent the hull's ship-local block extent
     * @param tints how each block looks
     */
    public FarHullGrid(BlockRegion extent, FarHullPalette tints) {
        this.extent = Objects.requireNonNull(extent, "extent");
        this.tints = Objects.requireNonNull(tints, "tints");
        int lengthX = extent.max().x() - extent.min().x() + 1;
        int lengthY = extent.max().y() - extent.min().y() + 1;
        int lengthZ = extent.max().z() - extent.min().z() + 1;
        int longest = Math.max(lengthX, Math.max(lengthY, lengthZ));
        this.cellBlocks = Math.max(1, (longest + FarHullLevel.MAX_SIZE - 1) / FarHullLevel.MAX_SIZE);
        this.sizeX = cells(lengthX);
        this.sizeY = cells(lengthY);
        this.sizeZ = cells(lengthZ);
        this.cells = new byte[sizeX * sizeY * sizeZ];
        this.keys = new char[cells.length];
    }

    /**
     * A block's sample key: a fixed hash of its ship-local position, 16 bits.
     *
     * @param x the block
     * @param y the block
     * @param z the block
     * @return the key, the same on every scan
     */
    static char key(int x, int y, int z) {
        int h = x * 0x9E3779B1 + y * 0x85EBCA77 + z * 0xC2B2AE3D;
        h ^= h >>> 16;
        h *= 0x7FEB352D;
        h ^= h >>> 15;
        h *= 0x846CA68B;
        h ^= h >>> 16;
        return (char) (h >>> 16);
    }

    private int cells(int length) {
        return Math.max(1, Math.min(FarHullLevel.MAX_SIZE, (length + cellBlocks - 1) / cellBlocks));
    }

    /** @return blocks on a side of one cell */
    public int cellBlocks() { return cellBlocks; }

    public int sizeX() { return sizeX; }

    public int sizeY() { return sizeY; }

    public int sizeZ() { return sizeZ; }

    /** @return the ship-local corner of cell (0, 0, 0) */
    public ModelPoint origin() {
        return new ModelPoint(extent.min().x(), extent.min().y(), extent.min().z());
    }

    /** @return solid blocks folded in */
    public long solidBlocks() { return solidBlocks; }

    /**
     * Folds one section's solid blocks in.
     *
     * @param section a section of the hull
     */
    public void accept(BlockSection section) {
        Objects.requireNonNull(section, "section");
        if (sealed) {
            throw new IllegalStateException("the grid was handed to the mesher");
        }
        if (section.isEmpty()) {
            return;
        }
        var entries = section.palette();
        int[] index = new int[entries.size()];
        boolean any = false;
        for (int i = 0; i < entries.size(); i++) {
            BlockSection.Entry entry = entries.get(i);
            index[i] = entry.solid() && !entry.isAir() ? colourOf(entry.type()) : 0;
            any |= index[i] != 0;
        }
        if (!any) {
            return;
        }
        BlockCell min = section.min();
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    int value = index[section.paletteIndex(dx, dy, dz)];
                    if (value != 0) {
                        mark(min.x() + dx, min.y() + dy, min.z() + dz, value);
                    }
                }
            }
        }
    }

    /**
     * Marks the cell a block falls in. Outside the extent is ignored: the extent is a bound, and a block outside it is
     * a hull that grew while being scanned, which the next scan sees.
     *
     * @param x the block, ship-local
     * @param y the block
     * @param z the block
     * @param colour a held colour's index, 1 to {@value #HELD}
     */
    void mark(int x, int y, int z, int colour) {
        int cx = Math.floorDiv(x - extent.min().x(), cellBlocks);
        int cy = Math.floorDiv(y - extent.min().y(), cellBlocks);
        int cz = Math.floorDiv(z - extent.min().z(), cellBlocks);
        if (cx < 0 || cy < 0 || cz < 0 || cx >= sizeX || cy >= sizeY || cz >= sizeZ) {
            return;
        }
        solidBlocks++;
        blocksOf[colour]++;
        int at = (cx * sizeY + cy) * sizeZ + cz;
        int previous = cells[at] & 0xff;
        char key = key(x, y, z);
        if (previous == 0 || key < keys[at] || key == keys[at] && palette[colour] > palette[previous]) {
            cells[at] = (byte) colour;
            keys[at] = key;
        }
    }

    private int colourOf(BlockTypeId type) {
        Integer known = byType.get(type);
        if (known != null) {
            return known;
        }
        int tint = tints.tint(type);
        int index = tint == FarHullPalette.INVISIBLE ? 0 : indexFor(tint & (FarHullLevel.LIT | 0xffffff));
        byType.put(type, index);
        return index;
    }

    /**
     * @return the held index of a colour, adding it; past {@value #HELD} colours, the nearest held one of its own light
     */
    private int indexFor(int tint) {
        Integer known = indexOf.get(tint);
        if (known != null) {
            return known;
        }
        boolean lit = (tint & FarHullLevel.LIT) != 0;
        if (colours < HELD - 1 || colours == HELD - 1 && (held(lit) == 0 || held(!lit) > 0)) {
            colours++;
            palette[colours] = tint;
            indexOf.put(tint, colours);
            return colours;
        }
        // The last place is kept for the other light, so there is always a held colour of this one.
        int best = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 1; i <= colours; i++) {
            if ((palette[i] & FarHullLevel.LIT) != (tint & FarHullLevel.LIT)) {
                continue;
            }
            long distance = distance(palette[i], tint);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        indexOf.put(tint, best);
        return best;
    }

    /** @return how many held colours have this light */
    private int held(boolean lit) {
        int n = 0;
        for (int i = 1; i <= colours; i++) {
            n += ((palette[i] & FarHullLevel.LIT) != 0) == lit ? 1 : 0;
        }
        return n;
    }

    private static long distance(int a, int b) {
        long dr = (a >> 16 & 255) - (b >> 16 & 255);
        long dg = (a >> 8 & 255) - (b >> 8 & 255);
        long db = (a & 255) - (b & 255);
        return dr * dr + dg * dg + db * db;
    }

    /**
     * Ends folding: from here the grid is the mesher's, read only.
     *
     * @return the frozen cells, colours and geometry
     */
    public Sealed seal() {
        sealed = true;
        int[] colourOf = colours <= FarHullLevel.MAX_PALETTE ? exactly() : shared();
        // Numbered in order of value, so the palette and every cell are the same whatever order the blocks came in.
        int[] values = Arrays.stream(colourOf, 1, colours + 1).filter(c -> c != 0).distinct().sorted().toArray();
        int[] used = new int[values.length + 1];
        System.arraycopy(values, 0, used, 1, values.length);
        byte[] renumber = new byte[HELD + 1];
        for (int i = 1; i <= colours; i++) {
            renumber[i] = colourOf[i] == 0 ? 0 : (byte) (Arrays.binarySearch(values, colourOf[i]) + 1);
        }
        for (int i = 0; i < cells.length; i++) {
            cells[i] = renumber[cells[i] & 0xff];
        }
        return new Sealed(origin(), cellBlocks, sizeX, sizeY, sizeZ, cells, keys, used, solidBlocks);
    }

    /** @return each held colour as it is drawn: itself, when she fits the palette */
    private int[] exactly() {
        return Arrays.copyOf(palette, colours + 1);
    }

    /**
     * Shares the two nearest colours of her blocks, of the same light, until she fits the palette; a colour no block
     * of hers has is dropped. The colours are taken in order of value and the first of equally near pairs is shared,
     * so the answer depends on her blocks alone.
     *
     * @return each held colour as it is drawn, 0 for one no block has
     */
    private int[] shared() {
        Integer[] order = new Integer[colours];
        for (int i = 0; i < colours; i++) {
            order[i] = i + 1;
        }
        Arrays.sort(order, (a, b) -> Integer.compare(palette[a], palette[b]));
        // A group of held colours: its blocks' weighted sums of red, green and blue, and its light.
        List<long[]> groups = new ArrayList<>();
        List<List<Integer>> members = new ArrayList<>();
        for (int index : order) {
            long n = blocksOf[index];
            if (n == 0) {
                continue;
            }
            int c = palette[index];
            groups.add(new long[] {(c >> 16 & 255) * n, (c >> 8 & 255) * n, (c & 255) * n, n, c & FarHullLevel.LIT});
            members.add(new ArrayList<>(List.of(index)));
        }
        while (groups.size() > FarHullLevel.MAX_PALETTE) {
            int first = -1;
            int second = -1;
            double nearest = Double.POSITIVE_INFINITY;
            for (int a = 0; a < groups.size(); a++) {
                for (int b = a + 1; b < groups.size(); b++) {
                    long[] p = groups.get(a);
                    long[] q = groups.get(b);
                    if (p[4] != q[4]) {
                        continue;
                    }
                    double dr = (double) p[0] / p[3] - (double) q[0] / q[3];
                    double dg = (double) p[1] / p[3] - (double) q[1] / q[3];
                    double db = (double) p[2] / p[3] - (double) q[2] / q[3];
                    double distance = dr * dr + dg * dg + db * db;
                    if (distance < nearest) {
                        nearest = distance;
                        first = a;
                        second = b;
                    }
                }
            }
            long[] into = groups.get(first);
            long[] from = groups.remove(second);
            for (int k = 0; k < 4; k++) {
                into[k] += from[k];
            }
            members.get(first).addAll(members.remove(second));
        }
        int[] colourOf = new int[colours + 1];
        for (int g = 0; g < groups.size(); g++) {
            long[] group = groups.get(g);
            int colour = (int) group[4] | mean(group[0], group[3]) << 16 | mean(group[1], group[3]) << 8
                    | mean(group[2], group[3]);
            for (int index : members.get(g)) {
                colourOf[index] = colour;
            }
        }
        return colourOf;
    }

    private static int mean(long sum, long blocks) {
        return (int) Math.min(255, (sum + blocks / 2) / blocks);
    }

    /**
     * A grid nobody writes any more.
     *
     * @param keys each cell's sample key: the least key of the blocks it holds
     * @param palette index 0 unused, then the colours in order of value
     */
    public record Sealed(ModelPoint origin, int cellBlocks, int sizeX, int sizeY, int sizeZ, byte[] cells,
            char[] keys, int[] palette, long solidBlocks) {

        public Sealed {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(cells, "cells");
            Objects.requireNonNull(keys, "keys");
            Objects.requireNonNull(palette, "palette");
            if (cells.length != sizeX * sizeY * sizeZ || keys.length != cells.length) {
                throw new IllegalArgumentException("cells do not match the grid's size");
            }
        }

        /**
         * A grid given cell by cell, each cell keyed as the block at its corner would be.
         *
         * @param palette index 0 unused, then the colours
         */
        public Sealed(ModelPoint origin, int cellBlocks, int sizeX, int sizeY, int sizeZ, byte[] cells,
                int[] palette, long solidBlocks) {
            this(origin, cellBlocks, sizeX, sizeY, sizeZ, cells,
                    cornerKeys(origin, cellBlocks, sizeX, sizeY, sizeZ), palette, solidBlocks);
        }

        private static char[] cornerKeys(ModelPoint origin, int cellBlocks, int sizeX, int sizeY, int sizeZ) {
            char[] keys = new char[sizeX * sizeY * sizeZ];
            int ox = (int) Math.floor(origin.x());
            int oy = (int) Math.floor(origin.y());
            int oz = (int) Math.floor(origin.z());
            for (int x = 0; x < sizeX; x++) {
                for (int y = 0; y < sizeY; y++) {
                    for (int z = 0; z < sizeZ; z++) {
                        keys[(x * sizeY + y) * sizeZ + z] = key(ox + x * cellBlocks, oy + y * cellBlocks,
                                oz + z * cellBlocks);
                    }
                }
            }
            return keys;
        }

        /** @return the palette index at a cell, 0 when empty */
        public int at(int x, int y, int z) {
            return cells[(x * sizeY + y) * sizeZ + z];
        }
    }
}
