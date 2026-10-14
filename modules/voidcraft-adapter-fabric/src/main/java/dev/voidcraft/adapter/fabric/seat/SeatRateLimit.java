package dev.voidcraft.adapter.fabric.seat;

/**
 * A per-second allowance for one seated player's requests, counted in server ticks (ADR-0125 D2).
 *
 * <p>A window opens at the first request and lasts 20 ticks; a request past the allowance inside it is not admitted.
 * A tick earlier than the window's start (a world whose clock was set back) opens a new window rather than refusing
 * everything until the clock catches up.
 */
final class SeatRateLimit {

    private static final int TICKS_PER_SECOND = 20;

    private final int perSecond;
    private boolean started;
    private long windowStart;
    private int count;

    /** @param perSecond how many requests a second are admitted */
    SeatRateLimit(int perSecond) {
        if (perSecond <= 0) {
            throw new IllegalArgumentException("perSecond must be positive");
        }
        this.perSecond = perSecond;
    }

    /**
     * Counts one request.
     *
     * @param tick the server tick it arrived on
     * @return whether it is inside the allowance
     */
    boolean admit(long tick) {
        if (!started || tick - windowStart >= TICKS_PER_SECOND || tick < windowStart) {
            started = true;
            windowStart = tick;
            count = 0;
        }
        count++;
        return count <= perSecond;
    }
}
