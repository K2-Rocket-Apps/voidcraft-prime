package dev.voidcraft.domain.surface;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import java.util.List;

/**
 * The one fold of a {@link BlockSection} into per-cell bit masks, shared by every bounded hull scan that reads sections
 * whole: {@code ExteriorShellService} (ADR-0148 D2) and the hull surface index (Issue #661). A mask is 64 longs, bit
 * {@link BlockSection#index(int, int, int)} of the section's 4,096 cells.
 *
 * <p><b>What counts as hull.</b> The port reports every non-air block as {@link BlockSection.Entry#solid() solid}.
 * Keep fittings such as slabs and panes, even when they do not seal a room. Exclude the water, lava and fire that
 * flow or spread into an open cell. Waterlogged fittings still occupy their cells.
 */
public final class SectionMasks {

    /** Longs in one section's mask. */
    public static final int WORDS = BlockSection.CELLS / Long.SIZE;

    private SectionMasks() {
    }

    /**
     * @param section a section read whole
     * @return the mask of its occupied cells, or {@code null} when none is
     */
    public static long[] occupied(BlockSection section) {
        if (section.isEmpty()) {
            return null;
        }
        List<BlockSection.Entry> palette = section.palette();
        boolean[] solid = new boolean[palette.size()];
        boolean any = false;
        for (int i = 0; i < palette.size(); i++) {
            BlockSection.Entry entry = palette.get(i);
            solid[i] = entry.solid() && !OpenCells.isOpen(entry.type());
            any |= solid[i];
        }
        return any ? fold(section, solid) : null;
    }

    /**
     * @param section a section read whole
     * @param type a block type
     * @return the mask of its cells holding that type, or {@code null} when none does
     */
    public static long[] ofType(BlockSection section, BlockTypeId type) {
        if (section.isEmpty()) {
            return null;
        }
        List<BlockSection.Entry> palette = section.palette();
        boolean[] match = new boolean[palette.size()];
        boolean any = false;
        for (int i = 0; i < palette.size(); i++) {
            match[i] = type.equals(palette.get(i).type());
            any |= match[i];
        }
        return any ? fold(section, match) : null;
    }

    private static long[] fold(BlockSection section, boolean[] chosen) {
        long[] mask = new long[WORDS];
        for (int dx = 0; dx < BlockSection.EDGE; dx++) {
            for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                    if (chosen[section.paletteIndex(dx, dy, dz)]) {
                        int index = BlockSection.index(dx, dy, dz);
                        mask[index >>> 6] |= 1L << index;
                    }
                }
            }
        }
        return mask;
    }

    /**
     * @param mask a mask, or {@code null} for none set
     * @param index a cell's {@link BlockSection#index(int, int, int)}
     * @return whether its bit is set
     */
    public static boolean get(long[] mask, int index) {
        return mask != null && (mask[index >>> 6] & (1L << index)) != 0;
    }

    /**
     * @param mask a mask, or {@code null}
     * @return its set bits
     */
    public static int count(long[] mask) {
        if (mask == null) {
            return 0;
        }
        int count = 0;
        for (long word : mask) {
            count += Long.bitCount(word);
        }
        return count;
    }
}
