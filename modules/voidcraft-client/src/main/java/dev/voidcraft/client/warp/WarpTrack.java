package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.State;

/**
 * Which of the Movie's sounds the crew are due, so each plays once a trip: the bed under warp, and the drop-out, which
 * starts a little before she arrives while her record still says she is in transit. The bed stops there and must stay
 * stopped: a bed started again in those last moments would sound the drop-out again with it, once a record.
 *
 * <p>Pure; the client thread's.
 */
public final class WarpTrack {

    /** How long before the drop-out its sound starts: the Movie's rise into the net. */
    public static final double DROP_LEAD_SECONDS = 1.6;

    /** Transwarp's: the far end cracks open ahead first. */
    public static final double TRANSWARP_DROP_LEAD_SECONDS = 3.0;

    private boolean dropped;
    private double lead = DROP_LEAD_SECONDS;
    /** The trip it was heard on, by its request. */
    private long trip = -1;
    private long owner;

    /** A trip is local to its ship. */
    public boolean startsBed(long ship, long request, Warp.Kind way, State before, State after, double secondsLeft,
            boolean playing) {
        if (ship != owner) {
            reset();
            owner = ship;
        }
        return startsBed(request, way, before, after, secondsLeft, playing);
    }

    /**
     * A crew record arrived.
     *
     * @param request the trip it tells of: what was heard on a trip stays heard, even by a player the picture was
     *     taken from and given back to on the way
     * @param way how she travels
     * @param before the state she was in
     * @param after the state she is in
     * @param secondsLeft the seconds left in her transit, NaN when unknown
     * @param playing whether a bed is sounding
     * @return whether to start the bed
     */
    public boolean startsBed(long request, Warp.Kind way, State before, State after, double secondsLeft,
            boolean playing) {
        if (after != State.TRANSIT) {
            return false;
        }
        lead = way == Warp.Kind.TRANSWARP ? TRANSWARP_DROP_LEAD_SECONDS : DROP_LEAD_SECONDS;
        if (request != trip || before == State.ENGAGING || secondsLeft > 2 * lead) {
            // A new trip, or an arrival put off after its sound had started.
            dropped = false;
        }
        trip = request;
        return !dropped && !playing;
    }

    /**
     * @param secondsLeft the seconds left in her transit, NaN when unknown
     * @return whether to start the drop-out's sound now; true once a trip
     */
    public boolean nearsDropOut(double secondsLeft) {
        if (dropped || !(secondsLeft <= lead)) {
            return false;
        }
        dropped = true;
        return true;
    }

    /**
     * @param before the state she was in
     * @param after the state she is in
     * @return whether she left warp without the drop-out's sound having started (a fault, an abort), so it starts now
     */
    public boolean leavesUnheard(State before, State after) {
        if (dropped || before != State.TRANSIT || after == State.TRANSIT) {
            return false;
        }
        dropped = true;
        return true;
    }

    /** Forgets the trip: a disconnect. */
    public void reset() {
        trip = -1;
        dropped = false;
    }
}
