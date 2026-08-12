package dev.voidcraft.model.time;

/**
 * A Minecraft server tick number.
 *
 * <p>ADR-0002 hangs its one-tick causal expectations on this: a command validated in P3 has its
 * effect in P6, its journal entry in P8, its acknowledgement in P9, and its actuator frame in P10,
 * all at the same tick. Stamping the tick on a value is what makes "the same tick" checkable rather
 * than assumed.
 *
 * @param tick the tick number, non-negative
 */
public record TickStamp(long tick) {

    public TickStamp {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative, got " + tick);
        }
    }

    /**
     * The following tick.
     *
     * @return this tick plus one
     */
    public TickStamp next() {
        return new TickStamp(Math.addExact(tick, 1L));
    }

    /**
     * Whether this stamp is strictly later than another.
     *
     * @param other the stamp to compare against
     * @return true when this tick is later
     */
    public boolean isAfter(TickStamp other) {
        return tick > other.tick;
    }
}
