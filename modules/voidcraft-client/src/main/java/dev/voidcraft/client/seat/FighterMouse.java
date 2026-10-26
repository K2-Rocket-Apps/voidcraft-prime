package dev.voidcraft.client.seat;

/** Tick-owned mouse demand; one sample survives all catch-up ticks in a client frame (ADR-0140). */
public final class FighterMouse {
    // Minecraft's Entity.turn uses 0.15 degrees per sensitivity-adjusted mouse unit. At the 90 degree/s
    // server target, 30 units in 50 ms request the same angle, before physical acceleration/rate limits.
    private static final double FULL_DEFLECTION = 30.0;
    private double horizontal;
    private double vertical;
    private Axes sampled;
    private long frameNanos = Long.MIN_VALUE;
    private long sampledAtNanos = Long.MIN_VALUE;

    /** Start a frame at a monotonic time, preserving mouse events accumulated since its last sample. */
    public void beginFrame(long nowNanos) {
        sampled = null;
        frameNanos = nowNanos;
    }

    /** Adds Minecraft's sensitivity-adjusted turn deltas; invalid samples are discarded. */
    public void add(double x, double y) {
        if (Double.isFinite(x) && Double.isFinite(y)) {
            horizontal = bound(horizontal + x);
            vertical = bound(vertical + y);
        }
    }

    /** Consume once per frame; catch-up ticks retain the sample. Right is negative yaw; down is positive pitch. */
    public Axes consume(double sensitivity) {
        if (sampled != null) {
            return sampled;
        }
        double elapsed = frameNanos == Long.MIN_VALUE || sampledAtNanos == Long.MIN_VALUE
                ? 0.05 : (frameNanos - sampledAtNanos) / 1e9;
        // Normalize mouse speed to a 50 ms sample. Rendering at 15 FPS must not multiply sensitivity compared
        // with a faster display. The finite window also bounds a stall or a clock discontinuity.
        elapsed = elapsed <= 0 ? 0.05 : Math.max(0.001, Math.min(0.25, elapsed));
        double scale = sensitivity(sensitivity) * 127.0 / FULL_DEFLECTION * 0.05 / elapsed;
        sampled = new Axes(axis(vertical * scale), axis(-horizontal * scale));
        sampledAtNanos = frameNanos;
        horizontal = 0;
        vertical = 0;
        return sampled;
    }

    /** No look, focus or mode transition may retain a steering delta. */
    public void reset() {
        horizontal = 0;
        vertical = 0;
        sampled = null;
        sampledAtNanos = frameNanos;
    }

    /** The finite, persisted flight sensitivity range. */
    public static double sensitivity(double value) {
        return Double.isFinite(value) ? Math.max(0.1, Math.min(4.0, value)) : 1.0;
    }

    private static double bound(double value) {
        return Math.max(-1_000_000, Math.min(1_000_000, value));
    }

    private static int axis(double value) {
        // Round magnitudes symmetrically: opposite mouse motion must give opposite commands.
        return (int) Math.copySign(Math.min(127, Math.floor(Math.abs(value) + 0.5)), value);
    }

    /** Ship-local pitch and yaw bytes. */
    public record Axes(int pitch, int yaw) {
    }
}
