package dev.voidcraft.client.warp;

/**
 * Leads a ship over from one road to another. A chase is staged for how many come and how big they are, and when either
 * turns out otherwise while she is on her way her road is laid anew, some way from the one she is on.
 */
public final class ChaseCarry {

    /** How long the way over takes. */
    static final double SECONDS = 1.5;

    private double[] off = new double[3];
    private long since;

    /**
     * @param was where the road she was on has her now
     * @param is where the new one has her
     * @param now the clock, nanoseconds
     */
    public void changed(double[] was, double[] is, long now) {
        double[] drawn = led(was, now);
        off = ChaseRoad.less(drawn, is);
        since = now;
    }

    /** @return where she is drawn, when her road has her at {@code at} */
    public double[] led(double[] at, long now) {
        return ChaseRoad.plus(at, off, 1 - WarpMotion.ease(0, SECONDS, (now - since) / 1e9));
    }
}
