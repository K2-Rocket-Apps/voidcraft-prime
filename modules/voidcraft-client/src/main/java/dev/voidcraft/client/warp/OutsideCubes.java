package dev.voidcraft.client.warp;

/**
 * The shapes the outside of a warp is drawn with (Issue #43, Boreshot): the cage of blocks, and one box and one square
 * for the light. Each is made once and never changed; {@code warp_cubes} works out where a block is from its number. It
 * names no Minecraft type.
 */
public final class OutsideCubes {

    /** Blocks to a batch, batches, and how many of those are collars of the cage; the rest are grit. */
    public static final int PER = 128;
    public static final int BATCHES = 14;
    public static final int RINGS = 11;
    /** The blocks of the whole cage. */
    public static final int COUNT = PER * BATCHES;
    /** A collar's inner layer of blocks, which is all of it that the coarse cage has, and the grit that keeps. */
    static final int INNER = 60;
    private static final int COARSE_GRIT = 48;

    /** Where a corner goes. */
    public interface Corners {

        /**
         * One corner; four make a face, and a face is seen from the side its corners run round anticlockwise.
         *
         * @param x the corner in the shape's own box
         * @param y the same
         * @param z the same
         * @param number the block's number
         * @param face 0 to 5: the sides toward -x, +x, -y, +y, -z and +z
         */
        void corner(float x, float y, float z, int number, int face);
    }

    private OutsideCubes() {
    }

    /**
     * @param number a block's number
     * @return whether the coarse cage has it: the one for fast graphics and for a ship far off
     */
    public static boolean coarse(int number) {
        return number % PER < (number / PER < RINGS ? INNER : COARSE_GRIT);
    }

    /**
     * @param fine the whole cage, or the coarse one
     * @return how many blocks {@link #cage} writes
     */
    public static int blocks(boolean fine) {
        return fine ? COUNT : RINGS * INNER + (BATCHES - RINGS) * COARSE_GRIT;
    }

    /**
     * Writes the cage: every block as six faces of a box from -1 to 1, seen from outside.
     *
     * @param fine the whole of it, or the coarse one
     * @param to where the corners go
     */
    public static void cage(boolean fine, Corners to) {
        for (int number = 0; number < COUNT; number++) {
            if (fine || coarse(number)) {
                box(number, -1, false, to);
            }
        }
    }

    /**
     * Writes a box from 0 to 1 seen from inside: only its far side is drawn, so it can be looked at from within.
     *
     * @param to where the corners go
     */
    public static void inside(Corners to) {
        box(0, 0, true, to);
    }

    /**
     * Writes a square from 0 to 1 across z.
     *
     * @param to where the corners go
     */
    public static void square(Corners to) {
        to.corner(0, 0, 0, 0, 5);
        to.corner(1, 0, 0, 0, 5);
        to.corner(1, 1, 0, 0, 5);
        to.corner(0, 1, 0, 0, 5);
    }

    private static void box(int number, int low, boolean inside, Corners to) {
        for (int face = 0; face < 6; face++) {
            int axis = face / 2;
            boolean high = (face & 1) == 1;
            for (int i = 0; i < 4; i++) {
                // Anticlockwise from outside on the high side of an axis, the other way round on the low side.
                int turn = high != inside ? i : 3 - i;
                boolean u = turn == 1 || turn == 2;
                boolean v = turn >= 2;
                boolean[] ends = {axis == 0 ? high : axis == 1 ? v : u, axis == 1 ? high : axis == 2 ? v : u,
                        axis == 2 ? high : axis == 0 ? v : u};
                to.corner(ends[0] ? 1 : low, ends[1] ? 1 : low, ends[2] ? 1 : low, number, face);
            }
        }
    }
}
