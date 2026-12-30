package dev.voidcraft.client.warp;

import java.util.function.LongSupplier;

/**
 * One time for all of one picture. A ship at warp speed goes metres in a millisecond, so her hull, the bubble round her
 * and the camera that follows her, each read off a clock of its own, would never quite be in the same place.
 */
public final class FrameClock {

    /** How long a frame may last before the time is taken to have moved on without one. */
    private static final long STALE = 250_000_000L;

    private final LongSupplier real;
    private long at;
    private long last;
    private boolean begun;

    /** @param real the running clock, nanoseconds */
    public FrameClock(LongSupplier real) {
        this.real = real;
    }

    /** A new frame begins. */
    public void begin() {
        at = real.getAsLong();
        begun = true;
    }

    /** @return the time this frame is drawn for, nanoseconds; the running clock while none is */
    public long now() {
        long time = real.getAsLong();
        long now = begun && time - at < STALE ? at : time;
        // A long frame that was given the running clock is not taken back.
        last = last == 0 || now - last > 0 ? now : last;
        return last;
    }

    /**
     * How far something is led to where it is going since it was last looked at.
     *
     * @param before when that was, nanoseconds
     * @param now the clock; an older reading than {@code before} leads it nowhere
     * @param seconds how long it takes for the most of the way
     * @return 0 to 1
     */
    public static double led(long before, long now, double seconds) {
        return 1 - Math.exp(-Math.max(0, now - before) / 1e9 / seconds);
    }
}
