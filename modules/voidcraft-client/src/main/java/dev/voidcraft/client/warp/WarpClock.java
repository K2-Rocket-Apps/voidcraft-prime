package dev.voidcraft.client.warp;

/**
 * The clock the warp display is drawn by (ADR-0171 Amendment 7).
 *
 * <p>Not thread safe; the client thread owns it.
 */
public final class WarpClock {

    /**
     * @param nanos the client's monotonic clock, nanoseconds
     * @param paused whether the game is paused now
     * @return the time to draw the warp display at, nanoseconds
     */
    public long read(long nanos, boolean paused) {
        return nanos;
    }
}
