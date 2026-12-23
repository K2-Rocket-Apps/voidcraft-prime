package dev.voidcraft.client.viewscreen;

/** What the picture of a ship's exterior camera is made of, by the player's graphics. */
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
        return fabulous ? NONE : WORLD;
    }
}
