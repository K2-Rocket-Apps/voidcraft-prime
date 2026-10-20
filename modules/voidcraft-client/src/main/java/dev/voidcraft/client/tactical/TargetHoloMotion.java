package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.util.Objects;

/**
 * The Target page's projector motion (ADR-0135 Amendment 1), as pure arithmetic of the client's clock: the boot-in
 * when what is drawn changes, and the scan sweep that passes over the model. It is presentation only: it says when a
 * line is drawn, never what is known.
 *
 * <p><b>Boot-in.</b> When the drawn thing changes (another contact is designated, or a contact's shape resolves) the
 * frame brackets trace in over the first {@link #BRACKETS_MS}, then the model assembles from the top down until
 * {@link #DURATION_MS}. With reduced motion there is no travelling reveal line: the model fades in over the same time.
 *
 * <p><b>Sweep.</b> A line passes down over the model for {@link #SWEEP_MS} of every {@link #SWEEP_PERIOD_MS}, and rests
 * between passes. Reduced motion or reduced flashing turns it off.
 */
public final class TargetHoloMotion {

    /** The whole boot-in. */
    public static final long DURATION_MS = 600L;

    /** The frame brackets' share of it. */
    public static final long BRACKETS_MS = 220L;

    /** When the model starts to assemble. */
    public static final long MODEL_FROM_MS = 160L;

    /** One sweep's pass. */
    public static final long SWEEP_MS = 1400L;

    /** From one sweep to the next. */
    public static final long SWEEP_PERIOD_MS = 4200L;

    private Object shown;
    private long since;

    /**
     * How far the boot-in has got for what is drawn now, restarting it when that changed.
     *
     * @param drawn what the projector draws (a key compared by value: the contact and the caption); null is nothing
     * @param nowMs the client's clock
     * @return the phase
     */
    public Phase boot(Object drawn, long nowMs) {
        if (shown == null && drawn == null) {
            return Phase.DONE;
        }
        if (!Objects.equals(shown, drawn)) {
            shown = drawn;
            since = nowMs;
        }
        return phase(nowMs - since);
    }

    /**
     * @param elapsedMs time since the boot-in started
     * @return its phase
     */
    public static Phase phase(long elapsedMs) {
        long t = Math.max(0L, elapsedMs);
        double brackets = Math.min(1.0, t / (double) BRACKETS_MS);
        double model = Math.max(0.0, Math.min(1.0, (t - MODEL_FROM_MS) / (double) (DURATION_MS - MODEL_FROM_MS)));
        return new Phase(brackets, model);
    }

    /**
     * Where the sweep is on the model, top 0 to bottom 1, or {@code NaN} while it rests or is turned off.
     *
     * @param nowMs the client's clock
     * @param accessibility the viewer's settings: reduced motion or reduced flashing turns the sweep off
     * @return the sweep's place, or {@code NaN}
     */
    public static double sweep(long nowMs, AccessibilityConfig accessibility) {
        if (accessibility.motionReduced() || accessibility.flashReduced()) {
            return Double.NaN;
        }
        long into = Math.floorMod(nowMs, SWEEP_PERIOD_MS);
        return into < SWEEP_MS ? into / (double) SWEEP_MS : Double.NaN;
    }

    /**
     * How far the boot-in has got.
     *
     * @param brackets the frame brackets traced, 0 to 1
     * @param model the model assembled, 0 to 1
     */
    public record Phase(double brackets, double model) {

        /** Fully booted. */
        public static final Phase DONE = new Phase(1.0, 1.0);

        /** @return whether the boot-in is over */
        public boolean done() {
            return brackets >= 1.0 && model >= 1.0;
        }
    }
}
