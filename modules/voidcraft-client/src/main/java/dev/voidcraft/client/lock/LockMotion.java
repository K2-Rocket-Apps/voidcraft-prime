package dev.voidcraft.client.lock;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.util.Objects;

/**
 * The motion rules of the lock indicator, in one place so no surface re-decides them.
 *
 * <p>Every rule takes published values and a client tick and nothing else: the arc eases between
 * two numbers the server sent, a settle and a decay are functions of how many ticks ago a published
 * transition was seen, and the pulse is a function of the tick. Nothing here advances a lock, and
 * none of it allocates, so it is safe on the render path.
 *
 * <p><b>Accessibility.</b> {@link AccessibilityConfig#motionReduced()} removes the settle, the
 * decay, and the easing — the display shows the published value at once — and steadies the pulse.
 * {@link AccessibilityConfig#flashReduced()} steadies the pulse. Removing motion never removes
 * information: the state word, the reason, and the quality number are drawn the same either way.
 */
public final class LockMotion {

    /** How many client ticks the brief emphasis after a lock is acquired lasts. */
    public static final int SETTLE_TICKS = 8;

    /** How many client ticks the emphasis on a loss takes to decay to a steady lost look. */
    public static final int LOSS_FADE_TICKS = 12;

    /** The fraction of the remaining distance a displayed value closes each tick. */
    static final double EASE_PER_TICK = 0.35;

    /** Within this distance a displayed value has arrived, so easing terminates in finite time. */
    static final double SNAP_DISTANCE = 0.004;

    /** Ticks per pulse: one second at the game's 20 ticks per second. */
    static final int PULSE_PERIOD_TICKS = 20;

    private static final double PULSE_FLOOR = 0.6;

    private LockMotion() {
    }

    /**
     * One step of a displayed value towards a published one.
     *
     * <p>A fixed fraction of the remaining distance, so the result is always between the two and
     * never past the target: the display can be behind the server but never ahead of it.
     *
     * @param shown the value drawn last tick
     * @param target the published value
     * @return the value to draw this tick
     */
    static double approach(double shown, double target) {
        double delta = target - shown;
        if (Math.abs(delta) <= SNAP_DISTANCE) {
            return target;
        }
        return shown + delta * EASE_PER_TICK;
    }

    /**
     * How much of a transient effect remains.
     *
     * @param elapsedTicks ticks since the transition was seen
     * @param durationTicks how long the effect lasts, positive
     * @return one at the transition, falling linearly to zero at {@code durationTicks}
     */
    static double remaining(long elapsedTicks, int durationTicks) {
        double left = 1.0 - (double) elapsedTicks / durationTicks;
        return Math.max(0.0, Math.min(1.0, left));
    }

    /**
     * The strength of the attention pulse on a warning or a loss.
     *
     * <p>Deterministic in the tick, so a replay pulses identically, as every other effect derived
     * from committed state does.
     *
     * @param tick the client tick
     * @param config the viewer's accessibility settings
     * @return a strength in {@code [0.6, 1]}, or exactly one — steady — for a viewer who reduced
     *     flashing or motion
     */
    public static double pulse(long tick, AccessibilityConfig config) {
        Objects.requireNonNull(config, "config");
        if (config.flashReduced() || config.motionReduced()) {
            return 1.0;
        }
        double phase = 2.0 * Math.PI * (tick % PULSE_PERIOD_TICKS) / PULSE_PERIOD_TICKS;
        return PULSE_FLOOR + (1.0 - PULSE_FLOOR) * 0.5 * (1.0 + Math.sin(phase));
    }
}
