package dev.voidcraft.model.block;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * One 16-cube of a ship's block space, read in one call: what each of its 4,096 cells holds, as a
 * palette and an index per cell.
 *
 * <p>This is how a capital hull is read without sampling it a cell at a time (Issue #270, ADR-0069).
 * A section that holds nothing is answered as {@linkplain #isEmpty() empty} without touching any of
 * its cells, which is most of a large hull's bounding box. A section that holds something carries
 * each distinct block once in its palette, so a reader decides what a hull-plate block means once
 * per section rather than once per plate.
 *
 * <p>Immutable: the index array is copied in and never handed out.
 */
public final class BlockSection {

    /** Cells along each edge of a section. */
    public static final int EDGE = 16;
    /** Cells in a section. */
    public static final int CELLS = EDGE * EDGE * EDGE;

    /**
     * What a cell of the palette holds: the same facts a {@link BlockSample} carries, less its cell, and the block's
     * other state properties (ADR-0144), which a whole-structure transfer such as a ship copy carries and a
     * per-cell sample does not.
     *
     * @param type what is in the cell
     * @param solid whether it blocks movement and seals a compartment boundary
     * @param facing which way the block was placed, empty when it has no facing
     * @param properties its state properties other than the facing, none when it declares none
     */
    public record Entry(BlockTypeId type, boolean solid, Optional<BlockFacing> facing, BlockProperties properties) {

        /** Empty space. */
        public static final Entry AIR = new Entry(BlockTypeId.AIR, false, Optional.empty());

        public Entry {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(properties, "properties");
        }

        /**
         * An entry that carries no state properties beyond its facing.
         *
         * @param type what is in the cell
         * @param solid whether it blocks movement and seals a compartment boundary
         * @param facing which way the block was placed, empty when it has no facing
         */
        public Entry(BlockTypeId type, boolean solid, Optional<BlockFacing> facing) {
            this(type, solid, facing, BlockProperties.NONE);
        }

        /** @return true for empty space */
        public boolean isAir() {
            return !solid && type.equals(BlockTypeId.AIR);
        }
    }

    private final BlockCell min;
    private final List<Entry> palette;
    private final short[] indices;

    private BlockSection(BlockCell min, List<Entry> palette, short[] indices) {
        this.min = min;
        this.palette = palette;
        this.indices = indices;
    }

    /**
     * A section that holds nothing.
     *
     * @param min its lowest cell; every coordinate a multiple of {@value #EDGE}
     * @return the section
     */
    public static BlockSection empty(BlockCell min) {
        return new BlockSection(requireAligned(min), List.of(Entry.AIR), null);
    }

    /**
     * A section that holds something.
     *
     * @param min its lowest cell; every coordinate a multiple of {@value #EDGE}
     * @param palette the distinct entries its cells hold
     * @param indices one palette index per cell, in {@link #index} order
     * @return the section
     */
    public static BlockSection of(BlockCell min, List<Entry> palette, short[] indices) {
        Objects.requireNonNull(palette, "palette");
        Objects.requireNonNull(indices, "indices");
        if (palette.isEmpty()) {
            throw new IllegalArgumentException("a section's palette holds at least one entry");
        }
        if (indices.length != CELLS) {
            throw new IllegalArgumentException("a section holds " + CELLS + " cells, not " + indices.length);
        }
        for (short index : indices) {
            if (index < 0 || index >= palette.size()) {
                throw new IllegalArgumentException("palette index " + index + " outside " + palette.size());
            }
        }
        return new BlockSection(requireAligned(min), List.copyOf(palette), indices.clone());
    }

    /** States within a single nonempty section, in local coordinates. */
    @FunctionalInterface
    public interface Cells<T> {
        T read(int x, int y, int z);
    }

    /**
     * Capture canonical states in index order. A state identity denotes one
     * palette entry for this read only. Neither the source nor its states
     * are retained. Only this method writes the freshly allocated indices,
     * so the defensive second copy required by {@link #of} is unnecessary.
     */
    public static <T> BlockSection capture(BlockCell min, Cells<T> cells, Function<T, Entry> describe) {
        requireAligned(min);
        var seen = new IdentityHashMap<T, Short>();
        var palette = new ArrayList<Entry>();
        short[] indices = new short[CELLS];
        int cursor = 0;
        T previous = null;
        short current = 0;
        for (int x = 0; x < EDGE; x++) {
            for (int y = 0; y < EDGE; y++) {
                for (int z = 0; z < EDGE; z++) {
                    T state = Objects.requireNonNull(cells.read(x, y, z));
                    // Long runs of empty space or identical plating need one lookup.
                    if (state != previous) {
                        Short known = seen.get(state);
                        if (known == null) {
                            known = (short) palette.size();
                            seen.put(state, known);
                            palette.add(describe.apply(state));
                        }
                        previous = state;
                        current = known;
                    }
                    indices[cursor++] = current;
                }
            }
        }
        return new BlockSection(min, List.copyOf(palette), indices);
    }

    /**
     * Where a cell's entry is kept: x, then y, then z, each 0..15 within the section.
     *
     * @param dx x within the section
     * @param dy y within the section
     * @param dz z within the section
     * @return the index
     */
    public static int index(int dx, int dy, int dz) {
        return (dx * EDGE + dy) * EDGE + dz;
    }

    /** @return the section's lowest cell */
    public BlockCell min() {
        return min;
    }

    /** @return true when every cell is empty space */
    public boolean isEmpty() {
        return indices == null;
    }

    /** @return the distinct entries this section's cells hold */
    public List<Entry> palette() {
        return palette;
    }

    /**
     * The palette index of one cell.
     *
     * @param dx x within the section
     * @param dy y within the section
     * @param dz z within the section
     * @return its index into {@link #palette()}
     */
    public int paletteIndex(int dx, int dy, int dz) {
        return indices == null ? 0 : indices[index(dx, dy, dz)];
    }

    /**
     * One cell's entry.
     *
     * @param dx x within the section
     * @param dy y within the section
     * @param dz z within the section
     * @return what it holds
     */
    public Entry entry(int dx, int dy, int dz) {
        return palette.get(paletteIndex(dx, dy, dz));
    }

    /**
     * One cell as the sample a per-cell read would have answered.
     *
     * @param dx x within the section
     * @param dy y within the section
     * @param dz z within the section
     * @return the sample
     */
    public BlockSample sample(int dx, int dy, int dz) {
        BlockCell cell = new BlockCell(min.x() + dx, min.y() + dy, min.z() + dz);
        Entry entry = entry(dx, dy, dz);
        return entry.isAir() ? BlockSample.empty(cell) : new BlockSample(cell, entry.type(), entry.solid(),
                entry.facing());
    }

    /**
     * The section containing a cell.
     *
     * @param cell the cell
     * @return the section's lowest cell
     */
    public static BlockCell sectionMinOf(BlockCell cell) {
        return new BlockCell(Math.floorDiv(cell.x(), EDGE) * EDGE, Math.floorDiv(cell.y(), EDGE) * EDGE,
                Math.floorDiv(cell.z(), EDGE) * EDGE);
    }

    private static BlockCell requireAligned(BlockCell min) {
        Objects.requireNonNull(min, "min");
        if (Math.floorMod(min.x(), EDGE) != 0 || Math.floorMod(min.y(), EDGE) != 0
                || Math.floorMod(min.z(), EDGE) != 0) {
            throw new IllegalArgumentException("a section starts on a multiple of " + EDGE + ": " + min);
        }
        return min;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof BlockSection that && min.equals(that.min) && palette.equals(that.palette)
                && Arrays.equals(indices, that.indices);
    }

    @Override
    public int hashCode() {
        return Objects.hash(min, palette, Arrays.hashCode(indices));
    }

    @Override
    public String toString() {
        return "BlockSection[" + min + ", " + (isEmpty() ? "empty" : palette.size() + " kinds") + "]";
    }
}
