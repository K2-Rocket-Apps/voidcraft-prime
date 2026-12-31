package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A hull's colours over a grid of whole-block cells, folded one section at a time (Issue #999). A cell is
 * {@code ceil(longest / 128)} blocks on a side, so the grid is at most {@value FarHullLevel#MAX_SIZE} cells a side.
 * Each cell holds a palette index (0 empty, else 1 to 63) and a 16-bit sample key: 3 bytes a cell, 6,291,456 bytes at
 * the most.
 *
 * <p><b>A cell's colour is a sample of its blocks.</b> Every block has a fixed key, a hash of its ship-local position
 * ({@link #key}); a cell takes the colour of its block with the least key (ties to the higher colour value). So a cell
 * is lit with a chance equal to the lit share of its solid blocks, decided by where the blocks are and nothing else:
 * the same blocks give the same cell whatever order their sections arrive in, on every scan, and a changed block can
 * change only the cell it stands in. A cell wholly of glowing blocks is always lit; one window among sixteen blocks
 * lights its cell one time in sixteen. The colours are numbered in order of value when sealed, so the palette does not
 * follow arrival order either, while a hull has at most 63 colours; past that, a colour is folded into the nearest
 * held one, which does depend on which came first. (The live run of 2026-12-28 drew the Cosco all window-blue when a
 * lit block won its whole cell.)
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
    private final int[] palette = new int[FarHullLevel.MAX_PALETTE + 1];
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
     * @param colour a palette index, 1 to 63
     */
    void mark(int x, int y, int z, int colour) {
        int cx = Math.floorDiv(x - extent.min().x(), cellBlocks);
        int cy = Math.floorDiv(y - extent.min().y(), cellBlocks);
        int cz = Math.floorDiv(z - extent.min().z(), cellBlocks);
        if (cx < 0 || cy < 0 || cz < 0 || cx >= sizeX || cy >= sizeY || cz >= sizeZ) {
            return;
        }
        solidBlocks++;
        int at = (cx * sizeY + cy) * sizeZ + cz;
        int previous = cells[at];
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

    /** @return the palette index of a colour, adding it, or the nearest held colour when the palette is full */
    private int indexFor(int tint) {
        Integer known = indexOf.get(tint);
        if (known != null) {
            return known;
        }
        if (colours < FarHullLevel.MAX_PALETTE) {
            colours++;
            palette[colours] = tint;
            indexOf.put(tint, colours);
            return colours;
        }
        int best = 1;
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
        // Numbered in order of value, so the palette and every cell are the same whatever order the blocks came in.
        Integer[] order = new Integer[colours];
        for (int i = 0; i < colours; i++) {
            order[i] = i + 1;
        }
        Arrays.sort(order, (a, b) -> Integer.compare(palette[a], palette[b]));
        int[] used = new int[colours + 1];
        byte[] renumber = new byte[FarHullLevel.MAX_PALETTE + 1];
        for (int i = 0; i < colours; i++) {
            used[i + 1] = palette[order[i]];
            renumber[order[i]] = (byte) (i + 1);
        }
        for (int i = 0; i < cells.length; i++) {
            cells[i] = renumber[cells[i]];
        }
        return new Sealed(origin(), cellBlocks, sizeX, sizeY, sizeZ, cells, keys, used, solidBlocks);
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
