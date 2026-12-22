package dev.voidcraft.client.warp;

/**
 * Hands one frame of Boreshot to the {@code warp_sky} shader: every uniform it has, by name, once. The list is here,
 * apart from the drawing, so that a test can hold it against the shader's own files without a graphics card.
 */
public final class BoreUniforms {

    /** Where the numbers go. An array is only lent: copy it before returning. */
    public interface Sink {

        /** A whole number. */
        void whole(String name, int value);

        /** A number. */
        void number(String name, float value);

        /** Two, three or four numbers. */
        void numbers(String name, float[] values);

        /** A 3 by 3 matrix, column by column. */
        void matrix(String name, float[] columns);
    }

    private BoreUniforms() {
    }

    /**
     * @param frame what the conductor says
     * @param view this picture's view
     * @param look how the picture is drawn
     * @param to where the uniforms go
     */
    public static void write(WarpConductor.Frame frame, BoreView view, WarpSkyLook look, Sink to) {
    }
}
