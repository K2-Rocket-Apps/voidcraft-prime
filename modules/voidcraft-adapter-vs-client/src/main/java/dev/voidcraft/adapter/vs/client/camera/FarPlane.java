package dev.voidcraft.adapter.vs.client.camera;

/**
 * How far away the player's view may end (ADR-0171).
 *
 * <p>Valkyrien Skies 2.4.11 moves the end of the view out to the farthest corner of the farthest ship this client has
 * loaded ({@code MixinGameRenderer.includeShipsIn}). A ship at warp is in her corridor, millions of blocks away, and
 * stays loaded for a moment for everyone who saw her go ({@code VsDepartureWatch}). With the near plane at 0.05 a far
 * plane past 2^20 (about 1.05 million) blocks, where {@code far + 0.05} rounds to {@code far} in single precision,
 * makes the projection's depth term exactly -1: the frustum's far plane then has no direction, its equation is not a
 * number, and every box fails the test against it. Nothing in the world was drawn, the hull round the player with
 * it, until she was unloaded or the player jumped after her.
 */
public final class FarPlane {

    /** Blocks. Far past any ship that can be made out, and well inside what the projection can hold. */
    public static final float LIMIT = 100_000f;

    private FarPlane() {
    }

    /**
     * @param far how far the view is asked to reach, blocks
     * @return how far it reaches
     */
    public static float within(float far) {
        return far <= LIMIT ? far : LIMIT;
    }
}
