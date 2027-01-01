package dev.voidcraft.adapter.engine.client.net;

/**
 * One server timeline per client connection. Packet arrivals tune the rate, never the render frame rate.
 * Times come from one monotonic nanosecond source. Sample once per frame for every ship on the connection.
 */
final class ShipPlaybackClock {
    private static final double NANOS_PER_TICK = 50_000_000.0;
    private static final int BUFFER = 2;
    private static final int JUMP = 10;
    private static final int MAX_PREDICTION = 40;
    private static final int GRACE = 5;

    private long newest = -1;
    private long received;
    private double drawn;
    private double drift;

    /** Returns false when this tick has already been superseded or delivered. */
    boolean accept(long tick, long now) {
        if (tick < 0) {
            throw new IllegalArgumentException("negative server tick");
        }
        if (tick <= newest) {
            return false;
        }
        double target = Math.max(0L, tick - BUFFER);
        double prior = newest < 0 ? target : time(now);
        drawn = Math.abs(target - prior) > JUMP ? target : prior;
        drift = target - drawn;
        received = now;
        newest = tick;
        return true;
    }

    long newestTick() {
        return Math.max(0, newest);
    }

    double time(long now) {
        if (newest < 0) {
            throw new IllegalStateException("no ship tick received");
        }
        double elapsed = Math.max(0L, now - received) / NANOS_PER_TICK;
        double adjustment = Math.copySign(Math.min(Math.abs(drift), elapsed * 0.1), drift);
        return Math.min(newest + (double) MAX_PREDICTION, drawn + elapsed + adjustment);
    }

    /** Prediction is bounded by the last pose for this ship even if other ships keep sending updates. */
    double poseTime(long tick, int next, boolean contact, long now) {
        if (tick < 0 || tick > newest || next < 0 || next > 255) {
            throw new IllegalArgumentException("invalid pose tick or interval");
        }
        int extra = contact ? 0 : Math.min(MAX_PREDICTION, next + GRACE);
        return Math.min(tick + (double) extra, time(now));
    }
}
