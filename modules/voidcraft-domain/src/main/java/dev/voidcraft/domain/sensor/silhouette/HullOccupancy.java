package dev.voidcraft.domain.sensor.silhouette;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

/**
 * Which cells of a coarse grid over a hull's extent hold any block, accumulated one section at a time, and the
 * exterior shell that follows from it (ADR-0134).
 *
 * <p>The grid's longest axis is always exactly {@code resolution} cells, so the grid says nothing about how long the
 * hull is in blocks (the size band says how big); a cell is that many blocks on every side, a fraction when the hull
 * is shorter than the resolution. A cell any part of a block falls in is occupied, so a block straddling two cells
 * marks both: that only ever closes an opening, never opens one. A coarse grid shows the hull's outline, not its
 * density. Not thread-safe: one scan owns one.
 */
public final class HullOccupancy {

    private final BlockRegion extent;
    private final double cellSize;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final BitSet occupied;

    /**
     * @param extent the hull's block extent, ship-local
     * @param resolution the cells along the longest axis, 1 to {@link HullSilhouette#MAX_RESOLUTION}
     */
    public HullOccupancy(BlockRegion extent, int resolution) {
        this.extent = Objects.requireNonNull(extent, "extent");
        if (resolution < 1 || resolution > HullSilhouette.MAX_RESOLUTION) {
            throw new IllegalArgumentException("resolution must be 1 to " + HullSilhouette.MAX_RESOLUTION);
        }
        int lengthX = extent.max().x() - extent.min().x() + 1;
        int lengthY = extent.max().y() - extent.min().y() + 1;
        int lengthZ = extent.max().z() - extent.min().z() + 1;
        int longest = Math.max(lengthX, Math.max(lengthY, lengthZ));
        this.cellSize = longest / (double) resolution;
        this.sizeX = cells(lengthX, longest, resolution);
        this.sizeY = cells(lengthY, longest, resolution);
        this.sizeZ = cells(lengthZ, longest, resolution);
        this.occupied = new BitSet(sizeX * sizeY * sizeZ);
    }

    /** Cells along one axis: the longest is exactly the resolution, the others in proportion, at least one. */
    private static int cells(int length, int longest, int resolution) {
        if (length == longest) {
            return resolution;
        }
        return Math.max(1, Math.min(resolution, (int) Math.ceil(length * (double) resolution / longest - 1e-9)));
    }

    /** @return blocks on a side of one cell, a fraction for a hull shorter than the resolution */
    public double cellSize() {
        return cellSize;
    }

    /**
     * Marks every cell a block falls in. A block outside the extent (the extent was read before the hull grew) is left
     * out rather than stretching the grid: the next scan reads the new extent.
     *
     * @param x the block, ship-local
     * @param y the block
     * @param z the block
     */
    public void mark(int x, int y, int z) {
        int bx = x - extent.min().x();
        int by = y - extent.min().y();
        int bz = z - extent.min().z();
        int x0 = first(bx);
        int x1 = last(bx, sizeX);
        int y0 = first(by);
        int y1 = last(by, sizeY);
        int z0 = first(bz);
        int z1 = last(bz, sizeZ);
        if (bx < 0 || by < 0 || bz < 0 || x0 >= sizeX || y0 >= sizeY || z0 >= sizeZ) {
            return;
        }
        for (int cx = x0; cx <= x1; cx++) {
            for (int cy = y0; cy <= y1; cy++) {
                for (int cz = z0; cz <= z1; cz++) {
                    occupied.set((cx * sizeY + cy) * sizeZ + cz);
                }
            }
        }
    }

    /** The first cell a block's near face [b, b + 1) falls in. */
    private int first(int block) {
        return (int) Math.floor(block / cellSize + 1e-9);
    }

    /** The last cell it reaches, within the grid. */
    private int last(int block, int size) {
        return Math.min(size - 1, (int) Math.ceil((block + 1) / cellSize - 1e-9) - 1);
    }

    /**
     * Marks every cell one section's blocks fall in. A section entry the Ship API reports as not solid is left out;
     * both adapters report every block that is not air as solid, so in practice any block counts (ADR-0134 D2).
     *
     * @param section a section of the hull, as {@code ShipBlockPort.readSection} read it
     */
    public void accept(BlockSection section) {
        Objects.requireNonNull(section, "section");
        if (section.isEmpty()) {
            return;
        }
        List<BlockSection.Entry> palette = section.palette();
        boolean[] solid = new boolean[palette.size()];
        boolean any = false;
        for (int index = 0; index < solid.length; index++) {
            solid[index] = palette.get(index).solid();
            any |= solid[index];
        }
        if (!any) {
            return;
        }
        BlockCell min = section.min();
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    if (solid[section.paletteIndex(dx, dy, dz)]) {
                        mark(min.x() + dx, min.y() + dy, min.z() + dz);
                    }
                }
            }
        }
    }

    /**
     * The exterior shell: every occupied cell with a face on empty space that a path of empty cells reaches from
     * outside the grid. An empty cell sealed inside the hull is not outside, so the walls round it are not in the
     * shell unless they also face out.
     *
     * @return the shell
     */
    public HullSilhouette shell() {
        // One empty cell of padding on every side is the outside every flood starts from.
        int px = sizeX + 2;
        int py = sizeY + 2;
        int pz = sizeZ + 2;
        BitSet outside = new BitSet(px * py * pz);
        ArrayDeque<int[]> open = new ArrayDeque<>();
        outside.set(0);
        open.add(new int[] {0, 0, 0});
        int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        BitSet shell = new BitSet(sizeX * sizeY * sizeZ);
        while (!open.isEmpty()) {
            int[] at = open.poll();
            for (int[] step : steps) {
                int x = at[0] + step[0];
                int y = at[1] + step[1];
                int z = at[2] + step[2];
                if (x < 0 || y < 0 || z < 0 || x >= px || y >= py || z >= pz) {
                    continue;
                }
                int padded = (x * py + y) * pz + z;
                if (outside.get(padded)) {
                    continue;
                }
                boolean inGrid = x >= 1 && y >= 1 && z >= 1 && x <= sizeX && y <= sizeY && z <= sizeZ;
                if (inGrid && occupied.get(((x - 1) * sizeY + (y - 1)) * sizeZ + (z - 1))) {
                    // Structure seen from outside: in the shell, and the flood goes no further through it.
                    shell.set(((x - 1) * sizeY + (y - 1)) * sizeZ + (z - 1));
                    continue;
                }
                outside.set(padded);
                open.add(new int[] {x, y, z});
            }
        }
        return new HullSilhouette(sizeX, sizeY, sizeZ, shell);
    }
}
