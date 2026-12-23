package dev.voidcraft.client.presentation;

/**
 * How far the far plane of the player's view may be. Valkyrien Skies moves it out to the furthest ship the client
 * holds. A ship that has just jumped, or one left behind by the ship the player jumped with, is held for some frames
 * more, millions of blocks off: a float then rounds the far plane out of the projection altogether, the game's own test
 * of what is in view finds nothing in view, and for those frames only the sky is drawn.
 */
public final class FarPlane {

    /**
     * As far as any ship is worth drawing: a hull of 100 m is a pixel or two wide there, and a server sends ships from
     * 128 m off unless its operator raises that. The projection can still tell this far plane from none.
     */
    static final float FURTHEST = 65_536;

    private FarPlane() {
    }

    /**
     * @param wanted the far plane as the game and its mods have it, in blocks
     * @return the far plane to use
     */
    public static float believed(float wanted) {
        return wanted > FURTHEST ? FURTHEST : wanted;
    }
}
