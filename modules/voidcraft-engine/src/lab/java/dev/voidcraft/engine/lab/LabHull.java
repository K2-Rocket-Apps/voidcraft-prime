package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.CellVisitor;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The blocks of one ship, with no table yet: which block is in which cell. The bow is toward +z and up is +y. */
public final class LabHull {

    private final String name;
    private final List<BlockTypeId> palette;
    private final int[] cells;
    private final short[] blocks;
    private final CellMask plate;

    private LabHull(String name, List<BlockTypeId> palette, int[] cells, short[] blocks, CellMask plate) {
        this.name = name;
        this.palette = palette;
        this.cells = cells;
        this.blocks = blocks;
        this.plate = plate;
    }

    public String name() {
        return name;
    }

    /** How many blocks there are. */
    public int count() {
        return blocks.length;
    }

    /** The cells of the 7 x 7 stone plate she was built on that are still under her. */
    public CellMask plate() {
        return plate;
    }

    public BlockCell cell(int index) {
        return new BlockCell(cells[3 * index], cells[3 * index + 1], cells[3 * index + 2]);
    }

    public BlockTypeId block(int index) {
        return palette.get(blocks[index]);
    }

    /** The same ship without the stone plate. Stone legs and stone ballast are blocks of the ship and stay. */
    public LabHull withoutPlate() {
        if (plate.count() == 0) {
            return this;
        }
        Builder rest = builder(name);
        for (int index = 0; index < count(); index++) {
            BlockCell cell = cell(index);
            if (!plate.contains(cell)) {
                rest.put(cell.x(), cell.y(), cell.z(), block(index));
            }
        }
        return rest.build();
    }

    /** Shows every cell with the row of its block in one table. */
    void forEach(MaterialTable table, CellVisitor visitor) {
        int[] rows = palette.stream().mapToInt(block -> table.number(block, Place.HULL)).toArray();
        for (int index = 0; index < count(); index++) {
            visitor.visit(cells[3 * index], cells[3 * index + 1], cells[3 * index + 2], rows[blocks[index]]);
        }
    }

    /** Her cells as a region wants them, with the row numbers of one table. */
    public BodyCells with(MaterialTable table) {
        BodyCells.Builder body = BodyCells.builder();
        forEach(table, body::put);
        return body.build();
    }

    @Override
    public String toString() {
        return name;
    }

    /** A solid box of one block, for tests that need no real ship. */
    public static LabHull box(String name, BlockTypeId block, int x, int y, int z) {
        Builder box = builder(name);
        for (int cy = 0; cy < y; cy++) {
            for (int cz = 0; cz < z; cz++) {
                for (int cx = 0; cx < x; cx++) {
                    box.put(cx, cy, cz, block);
                }
            }
        }
        return box.build();
    }

    /** Copy every original cell, preserving which stones belong to the construction plate. */
    Builder withGear(String suffix) {
        Builder with = builder(name + suffix);
        for (int index = 0; index < count(); index++) {
            BlockCell c = cell(index);
            if (plate.contains(c)) {
                with.plate(c.x(), c.y(), c.z(), block(index));
            } else {
                with.put(c.x(), c.y(), c.z(), block(index));
            }
        }
        return with;
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** Collects the blocks of a ship. A cell put twice keeps the last block. */
    public static final class Builder {

        /** Cells are kept as one number each: y, z, x, and how many came before. Sorting them gives cell order. */
        private static final int COUNTER = 25;

        private final String name;
        private final Map<BlockTypeId, Short> numbers = new HashMap<>();
        private final List<BlockTypeId> palette = new ArrayList<>();
        private final List<BlockCell> plate = new ArrayList<>();
        private long[] keys = new long[1024];
        private short[] blocks = new short[1024];
        private int count;

        private Builder(String name) {
            this.name = name;
        }

        public Builder put(int x, int y, int z, BlockTypeId block) {
            if (Math.abs(x) >= 4096 || Math.abs(y) >= 2048 || Math.abs(z) >= 4096) {
                throw new IllegalArgumentException(name + " has a block at " + x + ", " + y + ", " + z);
            }
            if (count == keys.length) {
                keys = Arrays.copyOf(keys, 2 * count);
                blocks = Arrays.copyOf(blocks, 2 * count);
            }
            keys[count] = key(x, y, z) << COUNTER | count;
            blocks[count++] = numbers.computeIfAbsent(block, added -> {
                palette.add(added);
                return (short) (palette.size() - 1);
            });
            return this;
        }

        private static long key(int x, int y, int z) {
            return ((y + 2048L) << 13 | z + 4096) << 13 | x + 4096;
        }

        /** A stone cell of the plate she stands on. Call it only for cells where the ship has nothing of her own. */
        public Builder plate(int x, int y, int z, BlockTypeId stone) {
            plate.add(new BlockCell(x, y, z));
            return put(x, y, z, stone);
        }

        public LabHull build() {
            long[] order = Arrays.copyOf(keys, count);
            Arrays.sort(order);
            int[] cells = new int[3 * count];
            short[] numbered = new short[count];
            int kept = 0;
            for (int index = 0; index < count; index++) {
                long key = order[index] >>> COUNTER;
                if (index + 1 < count && order[index + 1] >>> COUNTER == key) {
                    continue;
                }
                cells[3 * kept] = (int) (key & 8191) - 4096;
                cells[3 * kept + 1] = (int) (key >>> 26) - 2048;
                cells[3 * kept + 2] = (int) (key >>> 13 & 8191) - 4096;
                numbered[kept++] = blocks[(int) (order[index] & (1L << COUNTER) - 1)];
            }
            return new LabHull(name, List.copyOf(palette), Arrays.copyOf(cells, 3 * kept), Arrays.copyOf(numbered,
                    kept), CellMask.of(plate));
        }
    }
}
