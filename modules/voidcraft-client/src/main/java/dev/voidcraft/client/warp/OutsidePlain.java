package dev.voidcraft.client.warp;

import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * A ship going to warp drawn with nothing but coloured faces (Issue #43, Boreshot): for a shader pack, which owns the
 * frame, and for a driver that refuses the shaders. The same blocks in the same places as {@code warp_cubes}'s coarse
 * cage and the same shapes of light as {@code warp_cards}, without their fine light: no cut edges, no glow in depth. It
 * names no Minecraft type, makes no object for a frame, and writes at most what it is allowed.
 */
public final class OutsidePlain {

    /** The most faces of all pictures together in one view. */
    public static final int MAX_FACES = 6_000;

    /** Where a face's corners go, four at a time. */
    public interface Faces {

        /**
         * One corner.
         *
         * @param x metres from the camera along the world's x
         * @param y the same
         * @param z the same
         * @param red 0 to 1, as shown
         * @param green the same
         * @param blue the same
         * @param alpha the same
         */
        void corner(double x, double y, double z, float red, float green, float blue, float alpha);
    }

    /**
     * Writes the blocks: opaque, one layer of every collar and some grit, three faces at most each.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param allowed the most faces
     * @param faces where they go
     * @return how many it wrote
     */
    public int blocks(Frame frame, OutsideView view, int allowed, Faces faces) {
        return 0;

    }

    /**
     * Writes the shapes of light, to be added to what is behind them.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param allowed the most faces
     * @param faces where they go
     * @return how many it wrote
     */
    public int light(Frame frame, OutsideView view, int allowed, Faces faces) {
        return 0;

    }
}
