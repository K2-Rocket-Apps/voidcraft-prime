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
        return false;

    }

    /**
     * @param fine the whole cage, or the coarse one
     * @return how many blocks {@link #cage} writes
     */
    public static int blocks(boolean fine) {
        return 0;

    }

    /**
     * Writes the cage: every block as six faces of a box from -1 to 1, seen from outside.
     *
     * @param fine the whole of it, or the coarse one
     * @param to where the corners go
     */
    public static void cage(boolean fine, Corners to) {

    }

    /**
     * Writes a box from 0 to 1 seen from inside: only its far side is drawn, so it can be looked at from within.
     *
     * @param to where the corners go
     */
    public static void inside(Corners to) {

    }

    /**
     * Writes a square from 0 to 1 across z.
     *
     * @param to where the corners go
     */
    public static void square(Corners to) {

    }
}
