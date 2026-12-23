package dev.voidcraft.engine.body;

import java.util.ArrayList;
import java.util.List;

/** How many blocks a body has in each whole plane across one axis. */
final class PlaneCounts {

    private int low;
    private int[] blocks;

    PlaneCounts() {
        this.blocks = new int[0];
    }

    PlaneCounts(PlaneCounts from) {
        this.low = from.low;
        this.blocks = from.blocks.clone();
    }

    void add(int plane, int count) {
        if (blocks.length == 0) {
            low = plane - 8;
            blocks = new int[32];
        } else if (plane < low || plane >= low + blocks.length) {
            int first = Math.min(low, plane - blocks.length / 2);
            int end = Math.max(low + blocks.length, plane + blocks.length / 2);
            int[] more = new int[end - first];
            System.arraycopy(blocks, 0, more, low - first, blocks.length);
            low = first;
            blocks = more;
        }
        blocks[plane - low] += count;
    }

    /** The first plane that has a block, or 0 for a body without blocks. */
    int first() {
        for (int plane = 0; plane < blocks.length; plane++) {
            if (blocks[plane] != 0) {
                return low + plane;
            }
        }
        return 0;
    }

    /** One past the last plane that has a block. */
    int end() {
        for (int plane = blocks.length; plane > 0; plane--) {
            if (blocks[plane - 1] != 0) {
                return low + plane;
            }
        }
        return 0;
    }

    /** The blocks of each plane from the first one to the last one that has any. */
    List<Integer> counts() {
        List<Integer> counts = new ArrayList<>();
        for (int plane = first(); plane < end(); plane++) {
            counts.add(blocks[plane - low]);
        }
        return counts;
    }
}
