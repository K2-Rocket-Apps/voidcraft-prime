package dev.voidcraft.client.warp;

/**
 * The clock the warp display is drawn by (ADR-0171 Amendment 7): the monotonic clock, less the time the game was
 * paused. A singleplayer game's pause menu stops the server too, so no record comes while it is open, and that is not a
 * server that has gone silent. What the crew are shown stands still behind the menu and goes on from there.
 *
 * <p>Read it every tick and every frame, so a pause is seen as it begins and as it ends. Not thread safe; the client
 * thread owns it.
 */
public final class WarpClock {

    private long last;
    private boolean pausedAtLast;
    private long paused;

    /**
     * @param nanos the client's monotonic clock, nanoseconds
     * @param pausedNow whether the game is paused now
     * @return the time to draw the warp display at, nanoseconds: only differences between two of these mean anything
     */
    public long read(long nanos, boolean pausedNow) {
        if (pausedAtLast) {
            paused += nanos - last;
        }
        last = nanos;
        pausedAtLast = pausedNow;
        return nanos - paused;
    }
}
