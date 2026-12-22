package dev.voidcraft.client.warp;

/**
 * What the warp does to the light a ship's rooms have of their own (Boreshot): it sinks, so that the bore's light at
 * the windows is what the crew see by.
 */
public final class WarpRoomLight {

    private WarpRoomLight() {
    }

    /** @param frame what the conductor says; @return how far the warp has taken over her rooms, 0 to 1 */
    public static float hold(WarpConductor.Frame frame) {
        return 0;
    }

    /** @param frame what the conductor says; @return how much of the sky the bore has shut out, 0 to 1 */
    public static float shut(WarpConductor.Frame frame) {
        return 0;
    }

    /**
     * One texel of the game's light map.
     *
     * @param colour the game's own answer: alpha, blue, green, red
     * @param block the lamp light it is for, 0 to 15
     * @param sky the sky light it is for, 0 to 15
     * @param frame what the conductor says
     * @return the colour to use; the very same number when the warp has no hold
     */
    public static int texel(int colour, int block, int sky, WarpConductor.Frame frame) {
        return colour;
    }
}
