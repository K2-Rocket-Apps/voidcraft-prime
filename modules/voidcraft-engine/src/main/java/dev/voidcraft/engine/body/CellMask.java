package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** A set of cells of one body, one bit a cell. It never changes, so any thread may read it. */
public final class CellMask {

    /** No cells at all. */
    public static final CellMask EMPTY = new CellMask(new TreeMap<>());

    private final SortedMap<Long, long[]> bits;

    private CellMask(SortedMap<Long, long[]> bits) {
        this.bits = bits;
    }

    public static CellMask of(Collection<BlockCell> cells) {
        SortedMap<Long, long[]> bits = new TreeMap<>();
        for (BlockCell cell : cells) {
            int index = CellSection.index(cell.x(), cell.y(), cell.z());
            bits.computeIfAbsent(CellSection.key(cell.x(), cell.y(), cell.z()), key -> new long[64])[index >> 6]
                    |= 1L << index;
        }
        return new CellMask(bits);
    }

    public boolean contains(BlockCell cell) {
        long[] section = bits.get(CellSection.key(cell.x(), cell.y(), cell.z()));
        int index = CellSection.index(cell.x(), cell.y(), cell.z());
        return section != null && (section[index >> 6] >> index & 1L) != 0;
    }

    public int count() {
        return bits.values().stream().flatMapToLong(Arrays::stream).mapToInt(Long::bitCount).sum();
    }

    /** The cells in cell order. */
    public List<BlockCell> cells() {
        List<BlockCell> cells = new ArrayList<>();
        for (Map.Entry<Long, long[]> entry : bits.entrySet()) {
            long key = entry.getKey();
            for (int index = 0; index < CellSection.CELLS; index++) {
                if ((entry.getValue()[index >> 6] >> index & 1L) != 0) {
                    cells.add(new BlockCell(CellSection.firstX(key) + (index & 15),
                            CellSection.firstY(key) + (index >> 8), CellSection.firstZ(key) + (index >> 4 & 15)));
                }
            }
        }
        return cells;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CellMask mask && cells().equals(mask.cells());
    }

    @Override
    public int hashCode() {
        return cells().hashCode();
    }
}
