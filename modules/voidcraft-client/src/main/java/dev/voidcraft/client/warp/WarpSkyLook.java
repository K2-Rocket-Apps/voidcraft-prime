package dev.voidcraft.client.warp;

/**
 * How one picture's warp sky is drawn (Boreshot).
 *
 * @param kind what draws it
 * @param fast whether the cheaper version is drawn
 * @param smooth whether the finished picture's stepped edges are smoothed
 * @param steps the most wall steps the shader may take for one pixel
 */
public record WarpSkyLook(Kind kind, boolean fast, boolean smooth, int steps) {

    /** What draws the sky. */
    public enum Kind {
        /** Nothing: no warp is shown, or the player turned it off. */
        NONE,
        /** The {@code warp_sky} shader. */
        SHADER,
        /** Plain coloured walls: under a shader pack, or when the shader did not load. */
        PLAIN
    }

    /** The most wall steps a pixel, and with Fast graphics. */
    public static final int STEPS = 46;
    public static final int STEPS_FAST = 18;

    private static final WarpSkyLook NOTHING = new WarpSkyLook(Kind.NONE, true, false, 0);
    private static final WarpSkyLook WALLS = new WarpSkyLook(Kind.PLAIN, true, false, 0);
    private static final WarpSkyLook FULL = new WarpSkyLook(Kind.SHADER, false, true, STEPS);
    private static final WarpSkyLook CHEAP = new WarpSkyLook(Kind.SHADER, true, false, STEPS_FAST);

    /**
     * @param shown whether the conductor shows anything
     * @param loaded whether the shader is there to draw with
     * @param shaderPack whether a shader pack owns the picture
     * @param viewscreen whether this is a viewscreen's picture, not the player's own
     * @param fancy whether the player's graphics are better than Fast
     * @return how to draw it; one of a few kept objects, never a new one
     */
    public static WarpSkyLook of(boolean shown, boolean loaded, boolean shaderPack, boolean viewscreen,
            boolean fancy) {
        if (!shown) {
            return NOTHING;
        }
        if (shaderPack || !loaded) {
            return WALLS;
        }
        return viewscreen || !fancy ? CHEAP : FULL;
    }
}
