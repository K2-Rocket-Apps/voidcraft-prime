package dev.voidcraft.domain.sensor.silhouette;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.transporter.AppearanceMaterial;
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A hull's materials over a grid of its extent, folded one section at a time, and the appearance shell that follows
 * from it (ADR-0154 D3, plan section 6.6): the cells that face empty space reachable from outside, each with the most
 * prominent material its blocks hold. At DEEP a cell names an allow-listed block by its id and anything else by its
 * class; at BETTER every cell is a class. Nothing a flood from outside cannot reach is in the shell, so no interior is.
 * Not thread-safe: one scan owns one.
 */
public final class AppearanceGrid {

    /** The most cells one grid holds; a hull larger than this is folded coarser. */
    public static final int MAX_CELLS = 4_000_000;

    private final BlockRegion extent;
    private final boolean deep;
    private final double cellSize;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final byte[] cells;
    private final List<HullAppearanceShell.Material> palette = new ArrayList<>();
    private final Map<HullAppearanceShell.Material, Integer> indexOf = new HashMap<>();

    /**
     * @param extent the hull's block extent, ship-local
     * @param deep whether it is the DEEP grid (up to {@link HullAppearanceShell#MAX_DEEP} cells a side, block ids)
     *     rather than the BETTER one (up to {@link HullAppearanceShell#MAX_BETTER}, classes)
     */
    public AppearanceGrid(BlockRegion extent, boolean deep) {
        this.extent = Objects.requireNonNull(extent, "extent");
        this.deep = deep;
        int lengthX = extent.max().x() - extent.min().x() + 1;
        int lengthY = extent.max().y() - extent.min().y() + 1;
        int lengthZ = extent.max().z() - extent.min().z() + 1;
        int longest = Math.max(lengthX, Math.max(lengthY, lengthZ));
        int resolution = Math.min(longest, deep ? HullAppearanceShell.MAX_DEEP : HullAppearanceShell.MAX_BETTER);
        int[] sizes;
        while (true) {
            double size = longest / (double) resolution;
            sizes = new int[] {axis(lengthX, size, resolution), axis(lengthY, size, resolution),
                axis(lengthZ, size, resolution)};
            if ((long) sizes[0] * sizes[1] * sizes[2] <= MAX_CELLS || resolution <= 1) {
                break;
            }
            resolution--;
        }
        this.cellSize = longest / (double) resolution;
        this.sizeX = sizes[0];
        this.sizeY = sizes[1];
        this.sizeZ = sizes[2];
        this.cells = new byte[sizeX * sizeY * sizeZ];
    }

    private static int axis(int length, double size, int resolution) {
        return Math.max(1, Math.min(resolution, (int) Math.ceil(length / size - 1e-9)));
    }

    /** @return blocks on a side of one cell */
    public double cellSize() {
        return cellSize;
    }

    /** @return the grid's cells along x, y and z */
    public int[] size() {
        return new int[] {sizeX, sizeY, sizeZ};
    }

    /**
     * Folds one section's blocks in: each cell keeps the most prominent material of the blocks that fall in it.
     *
     * @param section a section of the hull
     */
    public void accept(BlockSection section) {
        Objects.requireNonNull(section, "section");
        if (section.isEmpty()) {
            return;
        }
        List<BlockSection.Entry> entries = section.palette();
        int[] material = new int[entries.size()];
        boolean any = false;
        for (int i = 0; i < entries.size(); i++) {
            BlockSection.Entry entry = entries.get(i);
            material[i] = entry.solid() && !entry.isAir() ? index(entry.type()) : 0;
            any |= material[i] != 0;
        }
        if (!any) {
            return;
        }
        BlockCell min = section.min();
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    int value = material[section.paletteIndex(dx, dy, dz)];
                    if (value != 0) {
                        mark(min.x() + dx, min.y() + dy, min.z() + dz, value);
                    }
                }
            }
        }
    }

    /**
     * Marks the cell a block falls in with its material, unless the cell already shows a more prominent one.
     *
     * @param x the block, ship-local
     * @param y the block
     * @param z the block
     * @param value its material index plus one
     */
    void mark(int x, int y, int z, int value) {
        int cx = (int) Math.floor((x - extent.min().x()) / cellSize + 1e-9);
        int cy = (int) Math.floor((y - extent.min().y()) / cellSize + 1e-9);
        int cz = (int) Math.floor((z - extent.min().z()) / cellSize + 1e-9);
        if (cx < 0 || cy < 0 || cz < 0 || cx >= sizeX || cy >= sizeY || cz >= sizeZ) {
            return;
        }
        int at = (cx * sizeY + cy) * sizeZ + cz;
        int held = cells[at] & 0xFF;
        if (held == 0 || palette.get(value - 1).material().prominence()
                > palette.get(held - 1).material().prominence()) {
            cells[at] = (byte) value;
        }
    }

    /** A block's material index plus one; past the palette's room, its class's. */
    private int index(BlockTypeId type) {
        AppearanceMaterial material = AppearanceMaterial.of(type);
        Optional<String> block = deep && material.allowListed() ? Optional.of(type.toString()) : Optional.empty();
        HullAppearanceShell.Material entry = new HullAppearanceShell.Material(material, block);
        Integer known = indexOf.get(entry);
        if (known != null) {
            return known;
        }
        if (palette.size() >= HullAppearanceShell.MAX_PALETTE) {
            // A hull of more kinds than the palette holds: the rest are drawn as their class.
            HullAppearanceShell.Material plain = new HullAppearanceShell.Material(material, Optional.empty());
            Integer fallback = indexOf.get(plain);
            if (fallback != null) {
                return fallback;
            }
            // Every slot is a named block: the nearest named block of the same class stands in.
            for (int i = 0; i < palette.size(); i++) {
                if (palette.get(i).material() == material) {
                    return i + 1;
                }
            }
            return 1;
        }
        palette.add(entry);
        indexOf.put(entry, palette.size());
        return palette.size();
    }

    /**
     * The exterior: the filled cells a flood of empty cells from outside the grid touches, every other cell left empty.
     *
     * @param target the contact's ship, by the key the console names it with
     * @param revision which scan
     * @param orientation her rotation, only for a DEEP shell sent while a lock is held
     * @return the shell
     */
    public HullAppearanceShell shell(long target, long revision, Optional<float[]> orientation) {
        int px = sizeX + 2;
        int py = sizeY + 2;
        int pz = sizeZ + 2;
        BitSet outside = new BitSet(px * py * pz);
        byte[] shell = new byte[cells.length];
        int[] queue = new int[Math.min(px * py * pz, 1 << 22)];
        int head = 0;
        int tail = 0;
        int size = 0;
        outside.set(0);
        queue[tail++] = 0;
        size++;
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (size > 0) {
            int padded = queue[head];
            head = (head + 1) % queue.length;
            size--;
            int ax = padded / (py * pz);
            int ay = (padded / pz) % py;
            int az = padded % pz;
            for (int[] step : steps) {
                int x = ax + step[0];
                int y = ay + step[1];
                int z = az + step[2];
                if (x < 0 || y < 0 || z < 0 || x >= px || y >= py || z >= pz) {
                    continue;
                }
                int next = (x * py + y) * pz + z;
                if (outside.get(next)) {
                    continue;
                }
                boolean inGrid = x >= 1 && y >= 1 && z >= 1 && x <= sizeX && y <= sizeY && z <= sizeZ;
                if (inGrid) {
                    int at = ((x - 1) * sizeY + (y - 1)) * sizeZ + (z - 1);
                    if (cells[at] != 0) {
                        shell[at] = cells[at];
                        continue;
                    }
                }
                if (size == queue.length) {
                    // The flood's queue is full: a pathological grid; what is reached so far is the shell.
                    break;
                }
                outside.set(next);
                queue[tail] = next;
                tail = (tail + 1) % queue.length;
                size++;
            }
        }
        return new HullAppearanceShell(target, revision, deep, sizeX, sizeY, sizeZ, (float) cellSize, palette,
                shell, deep ? orientation : Optional.empty());
    }
}
