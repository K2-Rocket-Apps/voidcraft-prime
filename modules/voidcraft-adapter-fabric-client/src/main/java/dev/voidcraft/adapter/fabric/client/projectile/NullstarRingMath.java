package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.NullstarTuning;

/**
 * Pure schedule for a Nullstar shockwave ring (ADR-0151 spec 12): the ring grows on a fixed visual
 * schedule (2/3/4 s for light/standard/capital) but never lags the server's committed wave radius,
 * holds while the server wave still runs, and fades over {@link #FADE_TICKS} once the wave has ended
 * and the visual schedule is done. Nothing here decides an outcome.
 */
public final class NullstarRingMath {

    /** Ticks a ring takes to fade after the wave ended and its schedule completed. */
    public static final int FADE_TICKS = 10;

    /** Overshoot of the final ring past the server's final radius, once the wave has ended. */
    public static final double END_OVERSHOOT = 1.15;

    /** Flash sprite lifetime. */
    public static final int FLASH_TICKS = 6;

    private NullstarRingMath() {
    }

    /** @return the grade's visual ring schedule, in ticks */
    public static int visualTicks(ComponentGrade grade) {
        return NullstarTuning.of(grade).ringVisualTicks();
    }

    /** Ticks after which a ring with no wave-end is dropped regardless (lost packet guard). */
    public static int deadlineTicks(ComponentGrade grade) {
        return NullstarTuning.of(grade).maxWaveTicks() + 40;
    }

    /**
     * @param grade launcher grade
     * @param ticks ticks since detonation (may be fractional)
     * @param serverRadius last committed server radius, cells
     * @param ended whether the server sent its wave end
     * @param finalRadius the visual target radius (server final radius once ended)
     * @return ring radius in blocks, never below {@code serverRadius}
     */
    public static double radius(ComponentGrade grade, double ticks, double serverRadius, boolean ended,
            double finalRadius) {
        double progress = clamp(ticks / visualTicks(grade));
        double target = ended ? finalRadius * END_OVERSHOOT : finalRadius;
        double visual = target * easeOut(progress);
        return Math.max(visual, Math.max(0.0, serverRadius));
    }

    /** Alpha when the wave ended at tick 0 or is still running: see {@link #alpha(ComponentGrade, double, long)}. */
    public static double alpha(ComponentGrade grade, double ticks, boolean ended) {
        return alpha(grade, ticks, ended ? 0L : -1L);
    }

    /**
     * @param grade launcher grade
     * @param ticks ticks since detonation
     * @param endedAtTick tick (since detonation) the wave end arrived, or negative while running
     * @return ring alpha in [0, 1]
     */
    public static double alpha(ComponentGrade grade, double ticks, long endedAtTick) {
        if (ticks < 0) {
            return 0.0;
        }
        double fadeStart;
        if (endedAtTick < 0) {
            fadeStart = deadlineTicks(grade);
        } else {
            fadeStart = Math.max(visualTicks(grade), endedAtTick);
        }
        if (ticks <= fadeStart) {
            return 1.0;
        }
        return clamp(1.0 - (ticks - fadeStart) / FADE_TICKS);
    }

    /** @return whether the ring is finished and may be dropped */
    public static boolean done(ComponentGrade grade, double ticks, long endedAtTick) {
        return ticks > 0 && alpha(grade, ticks, endedAtTick) <= 0.0;
    }

    /** Flash alpha over its {@link #FLASH_TICKS} life. */
    public static double flashAlpha(double ticks) {
        if (ticks < 0 || ticks >= FLASH_TICKS) {
            return 0.0;
        }
        return 1.0 - ticks / FLASH_TICKS;
    }

    /** Pre-end visual target: half the grade's terrain safety radius. */
    public static double provisionalRadius(ComponentGrade grade) {
        return NullstarTuning.of(grade).safetyRadius() * 0.5;
    }

    private static double easeOut(double t) {
        double inv = 1.0 - t;
        return 1.0 - inv * inv * inv;
    }

    private static double clamp(double v) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, v));
    }
}
