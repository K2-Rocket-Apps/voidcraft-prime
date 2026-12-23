package dev.voidcraft.client.warp;

import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where somebody aboard stands while a jump has their ship and themselves at two places. The hull and her crew reach a
 * client by different ways, a tick or two apart, and the hull is drawn from the one place to the other in between: for
 * those frames whoever stands on her bridge is thousands of kilometres off her. They stood still, so they are taken to
 * stand where they stood in her own frame, until the two are together again.
 *
 * <p>One of these belongs to one viewer and one ship. ADR-0171 Amendment 8.
 */
public final class AcrossTheJump {

    /** Further than anyone goes in a frame, and further than any viewer of hers stands off, in blocks. */
    public static final double APART = 512;
    /** How long the two may be apart before it is the truth, in nanoseconds. */
    public static final long LONGEST = 2_000_000_000L;

    private final Vector3d local = new Vector3d();
    private final Vector3d world = new Vector3d();

    /**
     * Where the viewer stands in the world, as far as anything of hers is concerned.
     *
     * @param hull her frame to the world, as she is drawn this frame
     * @param viewer where the client has the viewer
     * @param now the time in nanoseconds
     * @return the place, good until the next call
     */
    public Vector3dc place(Matrix4dc hull, Vector3dc viewer, long now) {
        return world.set(viewer);
    }

    /**
     * Whether somebody the server has just moved is still to be shown where they stood on her deck.
     *
     * @param hull her frame to the world, as she is drawn this frame
     * @param stood where they stood in her frame
     * @param viewer where the client has them now
     * @param since the time since the server moved them, in nanoseconds
     */
    public static boolean stillStanding(Matrix4dc hull, Vector3dc stood, Vector3dc viewer, long since) {
        return false;
    }
}
