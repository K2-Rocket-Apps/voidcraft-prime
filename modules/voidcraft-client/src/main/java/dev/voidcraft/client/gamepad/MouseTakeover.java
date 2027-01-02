package dev.voidcraft.client.gamepad;

/**
 * Tells a hand on the mouse from a nudged desk. Going back to the mouse takes a real movement within a short time; the
 * jumps the pointer makes when a menu opens or closes are none.
 */
public final class MouseTakeover {

    private static final double MOVED = 12;
    private static final long WITHIN = 250_000_000L;
    private static final long SETTLES = 200_000_000L;

    private double x;
    private double y;
    private boolean known;
    private double way;
    private long since;
    private long quietUntil;

    /** Forgets what moved, and everything that moves in the next moment. */
    public void ignore(long now) {
        quietUntil = now + SETTLES;
        known = false;
        way = 0;
    }

    /** @return whether the mouse has now really been moved */
    public boolean moved(double toX, double toY, long now) {
        double step = known ? Math.hypot(toX - x, toY - y) : 0;
        x = toX;
        y = toY;
        known = true;
        if (now - quietUntil < 0) {
            return false;
        }
        if (way == 0 || now - since > WITHIN) {
            since = now;
            way = 0;
        }
        way += step;
        if (way < MOVED) {
            return false;
        }
        way = 0;
        return true;
    }
}
