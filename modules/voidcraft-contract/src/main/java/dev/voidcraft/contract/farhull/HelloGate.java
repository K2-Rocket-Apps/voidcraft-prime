package dev.voidcraft.contract.farhull;

import java.util.OptionalInt;

/**
 * Paces one player's hellos to a stream the server sends (far hulls, served distant ground). A hello restarts the
 * player's stream, so everything in range is sent again; a client that sent them as fast as it could would have the
 * server resend everything every tick. A hello within {@link #GAP_TICKS} of the last one applied is held, and the last
 * one held is applied when the gap is over: never dropped, since the client emptied its store when it sent it.
 *
 * <p>Not thread-safe: the server thread's.
 */
public final class HelloGate {
    /** One a second: a client sends one when it joins, changes dimension or respawns, or changes its setting. */
    public static final int GAP_TICKS = 20;

    private long appliedAt = Long.MIN_VALUE / 2;
    private boolean held;
    private int heldValue;

    /**
     * @param value what the hello says
     * @param tick the server tick
     * @return whether to apply it now; when not, it is held for {@link #due}
     */
    public boolean offer(int value, long tick) {
        if (tick - appliedAt >= GAP_TICKS) {
            appliedAt = tick;
            held = false;
            return true;
        }
        held = true;
        heldValue = value;
        return false;
    }

    /**
     * @param tick the server tick
     * @return the held hello once its gap is over, once; empty otherwise
     */
    public OptionalInt due(long tick) {
        if (!held || tick - appliedAt < GAP_TICKS) {
            return OptionalInt.empty();
        }
        held = false;
        appliedAt = tick;
        return OptionalInt.of(heldValue);
    }
}
