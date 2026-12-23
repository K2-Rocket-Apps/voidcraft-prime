package dev.voidcraft.engine.body;

import java.util.ArrayList;
import java.util.List;

/** How many blocks a body has in each whole plane across one axis. */
final class PlaneCounts {

    private int low;
    private int[] blocks;
    private int first;
    private int end;

    PlaneCounts() {
        this.blocks = new int[0];
    }

    PlaneCounts(PlaneCounts from) {
        this.low = from.low;
        this.blocks = from.blocks.clone();
        this.first = from.first;
        this.end = from.end;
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
        if (blocks[plane - low] != 0) {
            boolean none = first == end;
            first = none ? plane : Math.min(first, plane);
            end = none ? plane + 1 : Math.max(end, plane + 1);
        }
        while (first < end && blocks[first - low] == 0) {
            first++;
        }
        while (first < end && blocks[end - 1 - low] == 0) {
            end--;
        }
        if (first == end) {
            first = 0;
            end = 0;
        }
    }

    /** The first plane that has a block, or 0 for a body without blocks. */
    int first() {
        return first;
    }

    /** One past the last plane that has a block. */
    int end() {
        return end;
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
