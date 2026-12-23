package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.model.space.BlockCell;

/**
 * The brute-force overlap test. It takes every block of one body, looks at every block of the other that could reach
 * it, and measures how deep the two boxes are in each other. A crushed block is the box that is left of it. It shares
 * no code with the engine.
 *
 * <p>So far it finds nothing.
 */
final class Overlap {

    /** The deepest pair, how many pairs were deeper than asked for, and where. */
    static final class Found {

        double deepest = Double.NEGATIVE_INFINITY;
        int pairs;
        String where = "";

        void add(double depth, double allowed, int[] one, int[] other) {
            if (depth > allowed) {
                pairs++;
            }
            if (depth > deepest) {
                deepest = depth;
                where = one[0] + ", " + one[1] + ", " + one[2] + " in " + other[0] + ", " + other[1] + ", " + other[2];
            }
        }
    }

    /** Says whether a pair is not to be counted, because no motion put it there. */
    interface Marked {

        boolean pair(BlockCell one, BlockCell other);
    }

    private Overlap() {
    }

    /**
     * How deep two bodies are in each other.
     *
     * @param allowed how deep a pair may be before it is counted
     */
    static Found bodies(JudgeBody one, BodyMotion oneAt, JudgeBody other, BodyMotion otherAt, double allowed,
            Marked marked) {
        return new Found();
    }

    /** How deep a body is in the ground. Ground cells are whole blocks that lie square to the region's axes. */
    static Found ground(JudgeBody body, BodyMotion at, JudgeGround ground, double allowed, Marked marked) {
        return new Found();
    }
}
