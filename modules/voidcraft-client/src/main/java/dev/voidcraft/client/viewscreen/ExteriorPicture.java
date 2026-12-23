package dev.voidcraft.client.viewscreen;

/**
 * What the picture of a ship's exterior camera is made of, by the player's graphics. Fabulous graphics and a shader
 * pack put a frame together from buffers of their own, and a second world drawn before that frame is done goes into
 * them: under Fabulous over the player's picture (ADR-0065 D4), under a pack it leaves the whole screen black. The sky
 * touches none of those buffers, and at warp the sky is what there is to see.
 */
public enum ExteriorPicture {
    /** The world as the camera sees it. */
    WORLD,
    /** The sky and the warp in it, without ships or blocks. */
    SKY,
    /** Nothing: the screen shows its status instead, and says why. */
    NONE;

    /**
     * @param fabulous whether the game draws with Fabulous graphics
     * @param shaderPack whether a shader pack is in use
     * @param atWarp whether the crew are shown a warp
     */
    public static ExteriorPicture of(boolean fabulous, boolean shaderPack, boolean atWarp) {
        if (!fabulous && !shaderPack) {
            return WORLD;
        }
        return atWarp ? SKY : NONE;
    }
}
