package dev.voidcraft.client.audio;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Where a punch-through's explosion has just been heard (ADR-0108 Amendment 2), so the hull impact the server sends
 * for the same hit, a moment later and a few blocks off, is not sounded again over it.
 *
 * <p>Points are in the struck ship's own space, as both packets carry them, so a ship that moves between the two is
 * still matched. Only the last {@link #REMEMBERED} are kept. One thread only.
 */
public final class ImpactSoundGate {

    /** How close, in blocks of her own space, a hull impact counts as the same place. */
    public static final double NEAR_BLOCKS = 6.0;
    /** How many client ticks apart the two may be. */
    public static final long WINDOW_TICKS = 2;
    /** The most remembered at once. */
    static final int REMEMBERED = 8;

    private record Heard(long ship, double x, double y, double z, long tick) {
    }

    private final Deque<Heard> heard = new ArrayDeque<>();

    /**
     * A punch-through's explosion was played.
     *
     * @param ship the struck ship's id
     * @param x the hull point, her own space
     * @param y the hull point's y
     * @param z the hull point's z
     * @param tick the client tick
     */
    public void punched(long ship, double x, double y, double z, long tick) {
        heard.addLast(new Heard(ship, x, y, z, tick));
        while (heard.size() > REMEMBERED) {
            heard.removeFirst();
        }
    }

    /**
     * Whether a punch-through was heard on this ship near this point lately.
     *
     * @param ship the struck ship's id
     * @param x the point, her own space
     * @param y the point's y
     * @param z the point's z
     * @param tick the client tick
     * @return true when the hull impact's own sound here would double it
     */
    public boolean heardNear(long ship, double x, double y, double z, long tick) {
        for (Heard one : heard) {
            double dx = one.x() - x;
            double dy = one.y() - y;
            double dz = one.z() - z;
            if (one.ship() == ship && Math.abs(tick - one.tick()) <= WINDOW_TICKS
                    && dx * dx + dy * dy + dz * dz <= NEAR_BLOCKS * NEAR_BLOCKS) {
                return true;
            }
        }
        return false;
    }

    /** Forgets everything: a new connection. */
    public void clear() {
        heard.clear();
    }
}
