package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * What of a hull an eye outside her sees, block for block (ADR-0182 Amendment 2). Pure, and run off the server thread
 * on sections already read.
 *
 * <p>ADR-0134's flood, at one block a cell: a flood of air from one empty cell of padding round her extent reaches
 * what is outside. Every block with a face on that air is in the shell. A see-through block in it (glass, a pane, a
 * slab, a fence, a door: whatever does not fill its cell, as the platform says) shows the blocks right behind it, one
 * block deep and no further, and a block seen that way is not looked through again. Air the flood cannot reach is
 * inside her, and nothing in it is sent; the palette holds only the blocks kept, so nothing inside is even named.
 *
 * <p>Bounded: an extent over {@link #MAX_EXTENT_CELLS} is refused before anything is read, a shell over
 * {@link #MAX_BLOCKS} blocks or {@link #MAX_PALETTE} kinds of block is refused, and the work is linear in her padded
 * extent. The same blocks give the same shell whatever order their sections were read in.
 */
public final class HullBlockShellBuilder {

    /**
     * The largest extent read: 2^22 cells. The Tempest's padded box is 3,088,152 cells (ADR-0164) and fits; the
     * Cosco's 22,230,600 does not, and she stays a far hull.
     */
    public static final int MAX_EXTENT_CELLS = 4_194_304;
    /** The most blocks a shell holds: 2^16. The Tempest's exterior is 58,641 cells (ADR-0164), the Cosco's 219,014. */
    public static final int MAX_BLOCKS = 65_536;
    /** The most kinds of block a shell holds. */
    public static final int MAX_PALETTE = 1_024;

    private static final byte AIR = 0;
    private static final byte OPAQUE = 1;
    private static final byte SEE_THROUGH = 2;

    /** What a build comes to. */
    public sealed interface Result {
        /** @param shell what an eye outside her sees */
        record Built(HullBlockShell shell) implements Result {
            public Built {
                Objects.requireNonNull(shell, "shell");
            }
        }

        /** @param why which cap she is over, in words for the log */
        record TooLarge(String why) implements Result {
            public TooLarge {
                Objects.requireNonNull(why, "why");
            }
        }
    }

    private HullBlockShellBuilder() {
    }

    /**
     * @param extent a hull's ship-local extent
     * @return whether a hull of this extent may be read at all
     */
    public static boolean fits(BlockRegion extent) {
        return reason(Objects.requireNonNull(extent, "extent")) == null;
    }

    /**
     * @param extent a hull's ship-local extent
     * @return why a hull of this extent is not read, or empty when she may be
     */
    public static java.util.Optional<String> whyTooLarge(BlockRegion extent) {
        return java.util.Optional.ofNullable(reason(Objects.requireNonNull(extent, "extent")));
    }

    private static String reason(BlockRegion extent) {
        long cells = (long) length(extent.min().x(), extent.max().x()) * length(extent.min().y(), extent.max().y())
                * length(extent.min().z(), extent.max().z());
        long padded = (long) (length(extent.min().x(), extent.max().x()) + 2)
                * (length(extent.min().y(), extent.max().y()) + 2) * (length(extent.min().z(), extent.max().z()) + 2);
        if (cells > MAX_EXTENT_CELLS || padded > 2L * MAX_EXTENT_CELLS) {
            return "her extent is " + cells + " cells, over " + MAX_EXTENT_CELLS;
        }
        return null;
    }

    private static int length(int min, int max) {
        return max - min + 1;
    }

    /**
     * @param extent her ship-local extent
     * @param sections the sections of it that were read; an empty one, or one left out, is air
     * @param seeThrough whether a kind of block shows what is behind it
     * @return her shell, or why she is too large for one
     */
    public static Result build(BlockRegion extent, List<BlockSection> sections, Predicate<BlockTypeId> seeThrough) {
        Objects.requireNonNull(extent, "extent");
        Objects.requireNonNull(sections, "sections");
        Objects.requireNonNull(seeThrough, "seeThrough");
        String over = reason(extent);
        if (over != null) {
            return new Result.TooLarge(over);
        }
        Grid grid = new Grid(extent);
        Map<BlockCell, BlockSection> bySection = new HashMap<>();
        Map<BlockTypeId, Boolean> clear = new HashMap<>();
        for (BlockSection section : sections) {
            if (section.isEmpty()) {
                continue;
            }
            bySection.put(section.min(), section);
            byte[] kinds = new byte[section.palette().size()];
            boolean any = false;
            for (int i = 0; i < kinds.length; i++) {
                BlockSection.Entry entry = section.palette().get(i);
                kinds[i] = entry.isAir() ? AIR : clear.computeIfAbsent(entry.type(), seeThrough::test)
                        ? SEE_THROUGH : OPAQUE;
                any |= kinds[i] != AIR;
            }
            if (any) {
                grid.fold(section, kinds);
            }
        }
        long[] outside = grid.flood();
        long[] kept = grid.seen(outside);
        int blocks = Grid.count(kept);
        if (blocks > MAX_BLOCKS) {
            return new Result.TooLarge("her shell is " + blocks + " blocks, over " + MAX_BLOCKS);
        }
        List<BlockCell> mins = new ArrayList<>(bySection.keySet());
        mins.sort(Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z));
        Map<BlockSection.Entry, Integer> palette = new LinkedHashMap<>();
        List<HullBlockShell.Section> out = new ArrayList<>();
        for (BlockCell min : mins) {
            BlockSection section = bySection.get(min);
            short[] cells = new short[BlockSection.CELLS];
            int held = 0;
            for (int dx = 0; dx < BlockSection.EDGE; dx++) {
                for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                    for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                        int at = grid.index(min.x() + dx, min.y() + dy, min.z() + dz);
                        if (at < 0 || !Grid.get(kept, at)) {
                            continue;
                        }
                        BlockSection.Entry entry = section.entry(dx, dy, dz);
                        Integer index = palette.get(entry);
                        if (index == null) {
                            if (palette.size() >= MAX_PALETTE) {
                                return new Result.TooLarge("her shell holds over " + MAX_PALETTE
                                        + " kinds of block");
                            }
                            index = palette.size();
                            palette.put(entry, index);
                        }
                        cells[BlockSection.index(dx, dy, dz)] = (short) (index + 1);
                        held++;
                    }
                }
            }
            if (held > 0) {
                out.add(new HullBlockShell.Section(min, cells, held));
            }
        }
        return new Result.Built(new HullBlockShell(extent, List.copyOf(palette.keySet()), out, blocks));
    }

    /** Her extent with one cell of padding round it, a byte a cell. */
    private static final class Grid {
        final int ox;
        final int oy;
        final int oz;
        final int sx;
        final int sy;
        final int sz;
        final byte[] kind;

        Grid(BlockRegion extent) {
            ox = extent.min().x() - 1;
            oy = extent.min().y() - 1;
            oz = extent.min().z() - 1;
            sx = length(extent.min().x(), extent.max().x()) + 2;
            sy = length(extent.min().y(), extent.max().y()) + 2;
            sz = length(extent.min().z(), extent.max().z()) + 2;
            kind = new byte[sx * sy * sz];
        }

        /** @return the cell's index, or -1 outside her extent (the padding included as outside) */
        int index(int x, int y, int z) {
            int gx = x - ox;
            int gy = y - oy;
            int gz = z - oz;
            if (gx < 1 || gy < 1 || gz < 1 || gx > sx - 2 || gy > sy - 2 || gz > sz - 2) {
                return -1;
            }
            return (gx * sy + gy) * sz + gz;
        }

        void fold(BlockSection section, byte[] kinds) {
            BlockCell min = section.min();
            for (int dx = 0; dx < BlockSection.EDGE; dx++) {
                for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                    for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                        byte k = kinds[section.paletteIndex(dx, dy, dz)];
                        if (k != AIR) {
                            int at = index(min.x() + dx, min.y() + dy, min.z() + dz);
                            if (at >= 0) {
                                kind[at] = k;
                            }
                        }
                    }
                }
            }
        }

        /** @return the air a flood from the padding reaches */
        long[] flood() {
            long[] reached = new long[(kind.length + 63) >>> 6];
            IntRing queue = new IntRing(Math.max(64, 2 * (sx * sy + sy * sz + sx * sz)));
            for (int x = 0; x < sx; x++) {
                for (int y = 0; y < sy; y++) {
                    for (int z = 0; z < sz; z++) {
                        if (x == 0 || y == 0 || z == 0 || x == sx - 1 || y == sy - 1 || z == sz - 1) {
                            int at = (x * sy + y) * sz + z;
                            set(reached, at);
                            queue.add(at);
                        }
                    }
                }
            }
            int strideX = sy * sz;
            while (!queue.isEmpty()) {
                int at = queue.poll();
                int z = at % sz;
                int y = (at / sz) % sy;
                int x = at / strideX;
                if (x > 0) {
                    visit(reached, queue, at - strideX);
                }
                if (x < sx - 1) {
                    visit(reached, queue, at + strideX);
                }
                if (y > 0) {
                    visit(reached, queue, at - sz);
                }
                if (y < sy - 1) {
                    visit(reached, queue, at + sz);
                }
                if (z > 0) {
                    visit(reached, queue, at - 1);
                }
                if (z < sz - 1) {
                    visit(reached, queue, at + 1);
                }
            }
            return reached;
        }

        private void visit(long[] reached, IntRing queue, int at) {
            if (kind[at] == AIR && !get(reached, at)) {
                set(reached, at);
                queue.add(at);
            }
        }

        /** @return the blocks with a face on outside air, and those one block behind a see-through one of them */
        long[] seen(long[] outside) {
            long[] kept = new long[outside.length];
            int strideX = sy * sz;
            int[] steps = {strideX, -strideX, sz, -sz, 1, -1};
            for (int at = 0; at < kind.length; at++) {
                if (kind[at] == AIR) {
                    continue;
                }
                // A block is never on the padding, so every step from it stays inside the grid.
                for (int step : steps) {
                    if (get(outside, at + step)) {
                        set(kept, at);
                        break;
                    }
                }
            }
            long[] behind = new long[kept.length];
            for (int at = 0; at < kind.length; at++) {
                if (kind[at] == SEE_THROUGH && get(kept, at)) {
                    for (int step : steps) {
                        if (kind[at + step] != AIR) {
                            set(behind, at + step);
                        }
                    }
                }
            }
            for (int i = 0; i < kept.length; i++) {
                kept[i] |= behind[i];
            }
            return kept;
        }

        static boolean get(long[] bits, int at) {
            return (bits[at >>> 6] & (1L << at)) != 0;
        }

        static void set(long[] bits, int at) {
            bits[at >>> 6] |= 1L << at;
        }

        static int count(long[] bits) {
            int n = 0;
            for (long word : bits) {
                n += Long.bitCount(word);
            }
            return n;
        }
    }

    /** A growing ring of ints: a flood's frontier. */
    private static final class IntRing {
        int[] items;
        int head;
        int size;

        IntRing(int capacity) {
            items = new int[capacity];
        }

        void add(int value) {
            if (size == items.length) {
                int[] grown = new int[items.length * 2];
                for (int i = 0; i < size; i++) {
                    grown[i] = items[(head + i) % items.length];
                }
                items = grown;
                head = 0;
            }
            items[(head + size++) % items.length] = value;
        }

        int poll() {
            int value = items[head];
            head = (head + 1) % items.length;
            size--;
            return value;
        }

        boolean isEmpty() {
            return size == 0;
        }
    }
}
