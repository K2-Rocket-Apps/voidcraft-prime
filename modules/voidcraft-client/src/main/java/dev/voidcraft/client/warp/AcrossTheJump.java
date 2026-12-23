package dev.voidcraft.client.warp;

import org.joml.Matrix4d;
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

    private final Matrix4d inverse = new Matrix4d();
    private final Vector3d stood = new Vector3d();
    private final Vector3d place = new Vector3d();
    private long together;
    private boolean known;

    /**
     * Where the viewer stands in the world, as far as anything of hers is concerned.
     *
     * @param hull her frame to the world, as she is drawn this frame
     * @param viewer where the client has the viewer
     * @param now the time in nanoseconds
     * @return the place, good until the next call
     */
    public Vector3dc place(Matrix4dc hull, Vector3dc viewer, long now) {
        hull.invert(inverse).transformPosition(viewer, place);
        if (known && now - together <= LONGEST && place.distanceSquared(stood) > APART * APART) {
            return hull.transformPosition(stood, place);
        }
        stood.set(place);
        together = now;
        known = true;
        return place.set(viewer);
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
        return since <= LONGEST && hull.transformPosition(stood, new Vector3d()).distance(viewer) > APART;
    }

    /**
     * Whether somebody the server has just moved may be taken onto her deck from where this client has her now. Not
     * while she has yet to come: they would be put back where she was, and tell the server so.
     *
     * @param hull her frame to the world, as this client has her
     * @param stood where they stood in her frame
     * @param viewer where the server put them
     * @param since the time since the server moved them, in nanoseconds
     */
    public static boolean boards(Matrix4dc hull, Vector3dc stood, Vector3dc viewer, long since) {
        return !stillStanding(hull, stood, viewer, since);
    }
}
