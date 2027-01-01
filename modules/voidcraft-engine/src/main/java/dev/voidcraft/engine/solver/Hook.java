package dev.voidcraft.engine.solver;

import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.BlockCell;

/**
 * A place where a block of one hull was driven into a block of another and is hooked in it. It is remembered from one
 * step to the next, in the axes of the two bodies, so it turns and moves with them.
 */
final class Hook {

    /** Its block of the first and of the second body of the contact; null when that one broke and none is behind it. */
    BlockCell first;
    BlockCell second;
    /** Whether a face of the first body's block was driven into the other one, or the other way round. */
    boolean firstDrives;
    /** The middle of the place on that face, and the way the face went, in the axes of the body it belongs to. */
    double[] place;
    double[] way;
    /** The same place in the other body when it was driven in last, in the axes of that body. */
    double[] deepest;
    /** Two arms from the centre of the patch, remembered in both blocks at the time of the bite. */
    record Span(ModelVector u, ModelVector v, ModelVector caughtU, ModelVector caughtV) {
    }

    Span span;
    /** Bits of the four samples that have pulled clear since then. */
    int clear;
    /** The size of the place in square metres, and how far it was driven in, in blocks. */
    double area;
    double depth;
    /** Inward travel beyond the paid depth of the most recent partial press. */
    double slack;
    /** Nonuniform remaining distances in the same order as the four release bits. */
    private double[] remaining;

    double gap(int point) {
        return remaining == null ? slack : remaining[point];
    }

    boolean uneven() {
        return remaining != null;
    }

    void uniform(double value) {
        slack = value;
        remaining = null;
    }

    void distances(double[] values) {
        double largest = 0;
        for (double value : values) {
            if (!(value >= 0 && Double.isFinite(value))) {
                throw new IllegalArgumentException("invalid hook travel");
            }
            largest = Math.max(largest, value);
        }
        slack = largest;
        remaining = values[0] == slack && values[1] == slack && values[2] == slack && values[3] == slack
                ? null : values.clone();
    }

    /** Joules it has taken so far. */
    double taken;
    /** Its place among the others while {@link HookList} looks for hooks. It is not remembered. */
    int order;

    Hook copy() {
        Hook copy = new Hook();
        copy.first = first;
        copy.second = second;
        copy.biteFrom(this);
        return copy;
    }

    /** The geometry and spent work describe one bite. Transfer them together. */
    void biteFrom(Hook source) {
        firstDrives = source.firstDrives;
        // The numbers in an array are never changed, only the array as a whole.
        place = source.place;
        way = source.way;
        deepest = source.deepest;
        span = source.span;
        clear = source.clear;
        area = source.area;
        depth = source.depth;
        slack = source.slack;
        remaining = source.remaining;
        taken = source.taken;
    }

    /** The same hook when the second body goes first. */
    Hook swapped() {
        Hook other = copy();
        other.first = second;
        other.second = first;
        other.firstDrives = !firstDrives;
        return other;
    }

    /** The signed face in the driving block's own axes. */
    static int face(double[] direction) {
        int axis = Patches.front(direction[0], direction[1], direction[2]);
        return 2 * axis + (direction[axis] < 0 ? 1 : 0);
    }

    /** Whether there is a block on both sides, so that it can pull. */
    boolean holds() {
        return first != null && second != null;
    }

    BlockCell of(boolean ofFirst) {
        return ofFirst ? first : second;
    }

    void of(boolean ofFirst, BlockCell cell) {
        if (ofFirst) {
            first = cell;
        } else {
            second = cell;
        }
    }
}
