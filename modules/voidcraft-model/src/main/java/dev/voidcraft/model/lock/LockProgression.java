package dev.voidcraft.model.lock;

import java.util.Objects;

/**
 * The arithmetic of one lock tick: how a solution's quality and any interference against it become
 * a cause, and what that cause does to the lock's progress and clocks.
 *
 * <p>Pure, deterministic, and free of identity, on the same pattern as {@code ScanProgression} and
 * {@code PointDefenseEngagementMath}. Nothing here can see a target: the caller supplies the
 * quality the observer's own knowledge already justifies, so a lock is a function of what the crew
 * knows and can never become a back channel to what is actually out there.
 *
 * <p>The state a step lands in is taken from {@link LockLifecycle} rather than written out here.
 * Deciding the cause in one place and the destination in another is what keeps the published state
 * machine and the arithmetic from disagreeing: a cause this class picks that the table refuses is a
 * programming error and throws, rather than silently producing a state the table says is
 * impossible.
 *
 * <h2>Attributing a fall to electronic warfare</h2>
 *
 * <p>Interference is supplied separately from quality rather than pre-multiplied into it, because
 * the cause has to distinguish "the target got further away" from "something is jamming us". The
 * rule is exactly one comparison: the fall is attributed to interference when the raw quality would
 * have cleared the threshold and the interfered quality does not. A jammer that is not actually
 * changing the outcome is not reported as the reason for anything.
 *
 * <p>Interference therefore degrades and stalls, but never breaks a lock in one tick — that is
 * {@link LockLifecycle}'s table, and this class honours it by never emitting
 * {@link LockCause#SIGNAL_LOST} for a shortfall the raw quality did not itself have. Sustained
 * jamming still loses the lock, through the grace clock, which is the difference between a
 * countermeasure and an off switch.
 */
public final class LockProgression {

    private LockProgression() {
    }

    /**
     * The first tick of a lock: a seat has designated a target and acquisition begins.
     *
     * @param tuning the lock tuning
     * @return the opening step, always {@link LockCause#DESIGNATED} into
     *     {@link LockState#ACQUIRING}
     */
    public static LockStep begin(LockTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        return step(LockState.UNLOCKED, LockCause.DESIGNATED, 0, tuning);
    }

    /**
     * Advances one retained lock by one tick.
     *
     * @param current where the lock is now; its state must be one {@link LockState#retained()}
     *     reports
     * @param qualityPermille the quality the observer's own knowledge justifies, before
     *     interference, 0 to 1000
     * @param interferencePermille how hard electronic warfare is working against this lock, 0 to
     *     1000
     * @param plotted whether the observer still holds a plotted contact on the target
     * @param designated whether this is still the seat's currently designated target. A retained
     *     lock that is not fed collapses to zero quality either way, but only a designated one that
     *     collapses is a real signal loss; one the seat stopped designating breaks as
     *     {@link LockCause#UNDESIGNATED} instead, so a deliberate release is a fact on the wire
     *     rather than an inference (Issue #182)
     * @param tuning the lock tuning
     * @return the cause and the resulting cycle
     */
    public static LockStep advance(
            LockCycle current,
            int qualityPermille,
            int interferencePermille,
            boolean plotted,
            boolean designated,
            LockTuning tuning) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(tuning, "tuning");
        requirePermille(qualityPermille, "qualityPermille");
        requirePermille(interferencePermille, "interferencePermille");
        if (!current.state().retained()) {
            throw new IllegalArgumentException(
                    "only a retained lock advances, got " + current.state());
        }
        int effective = effectiveQualityPermille(qualityPermille, interferencePermille);
        if (current.state() == LockState.BROKEN) {
            return broken(current, effective, plotted, tuning);
        }
        if (!plotted) {
            return step(current.state(), LockCause.KNOWLEDGE_LOST, 0, tuning);
        }
        if (effective < tuning.breakThresholdPermille()
                && qualityPermille < tuning.breakThresholdPermille()) {
            LockCause cause = designated ? LockCause.SIGNAL_LOST : LockCause.UNDESIGNATED;
            return step(current.state(), cause, 0, tuning);
        }
        return switch (current.state()) {
            case ACQUIRING -> acquiring(
                    current, qualityPermille, interferencePermille, effective, tuning);
            case LOCKED, DEGRADED -> held(
                    current, qualityPermille, interferencePermille, effective, tuning);
            default -> throw new IllegalStateException("unreachable state " + current.state());
        };
    }

    /**
     * What a lock in this cycle actually delivers to guidance.
     *
     * <p>An acquisition in progress delivers nothing, which is what makes launching early an
     * unguided launch rather than a slightly worse guided one. A degraded lock delivers a tuned
     * fraction, so losing the hold threshold costs accuracy before it costs the shot.
     *
     * @param cycle the lock's cycle
     * @param qualityPermille the quality the observer's knowledge justifies, before interference
     * @param interferencePermille how hard electronic warfare is working against this lock
     * @param tuning the lock tuning
     * @return the quality guidance may steer by, 0 to 1000
     */
    public static int deliveredQualityPermille(
            LockCycle cycle, int qualityPermille, int interferencePermille, LockTuning tuning) {
        Objects.requireNonNull(cycle, "cycle");
        Objects.requireNonNull(tuning, "tuning");
        requirePermille(qualityPermille, "qualityPermille");
        requirePermille(interferencePermille, "interferencePermille");
        int effective = effectiveQualityPermille(qualityPermille, interferencePermille);
        return switch (cycle.state()) {
            case LOCKED -> effective;
            case DEGRADED -> (int) ((long) effective * tuning.degradedQualityPermille() / 1000L);
            default -> 0;
        };
    }

    /**
     * The quality that survives interference.
     *
     * @param qualityPermille the quality before interference, 0 to 1000
     * @param interferencePermille the interference against it, 0 to 1000
     * @return the interfered quality, 0 to 1000
     */
    public static int effectiveQualityPermille(int qualityPermille, int interferencePermille) {
        requirePermille(qualityPermille, "qualityPermille");
        requirePermille(interferencePermille, "interferencePermille");
        return (int) ((long) qualityPermille * (1000L - interferencePermille) / 1000L);
    }

    private static LockStep broken(
            LockCycle current, int effective, boolean plotted, LockTuning tuning) {
        if (plotted && effective >= tuning.holdThresholdPermille()) {
            // Reacquisition is cheaper than acquisition in both the ways it can be, and it has to
            // be or retaining a broken lock would be worse than dropping it: it converts at the
            // *hold* threshold rather than the harder acquire one, and it restarts with the tuned
            // share of its progress rather than at nothing. A review measured the earlier version
            // — acquire threshold, zero progress — holding a seat's slot for its whole retention
            // window and then costing one extra tick to reach precisely the state a fresh
            // designation reaches immediately.
            return step(LockState.BROKEN, LockCause.REACQUIRED,
                    tuning.reacquireProgressPermille(), tuning);
        }
        int retained = current.retentionTicksRemaining() - 1;
        if (retained <= 0) {
            return step(LockState.BROKEN, LockCause.EXPIRED, 0, tuning);
        }
        LockState next = LockLifecycle.next(LockState.BROKEN, LockCause.RETAINED).orElseThrow();
        return new LockStep(LockCause.RETAINED, new LockCycle(next, 0, 0, retained));
    }

    private static LockStep acquiring(
            LockCycle current,
            int qualityPermille,
            int interferencePermille,
            int effective,
            LockTuning tuning) {
        if (effective >= tuning.acquireThresholdPermille()) {
            int progress = Math.min(1000, current.progressPermille() + tuning.acquireStepPermille());
            if (progress >= 1000) {
                return step(LockState.ACQUIRING, LockCause.ACQUIRED, 1000, tuning);
            }
            return step(LockState.ACQUIRING, LockCause.PROGRESS, progress, tuning);
        }
        int progress = Math.max(0, current.progressPermille() - tuning.progressDecayPermille());
        LockCause cause = jammed(qualityPermille, interferencePermille, effective,
                tuning.acquireThresholdPermille())
                ? LockCause.INTERFERENCE
                : LockCause.PROGRESS;
        return step(LockState.ACQUIRING, cause, progress, tuning);
    }

    private static LockStep held(
            LockCycle current,
            int qualityPermille,
            int interferencePermille,
            int effective,
            LockTuning tuning) {
        if (effective >= tuning.holdThresholdPermille()) {
            LockCause cause = current.state() == LockState.LOCKED
                    ? LockCause.SUSTAINED
                    : LockCause.QUALITY_RECOVERED;
            return step(current.state(), cause, 1000, tuning);
        }
        if (current.state() == LockState.DEGRADED) {
            int grace = current.graceTicksRemaining() - 1;
            if (grace <= 0) {
                return step(LockState.DEGRADED, LockCause.GRACE_EXPIRED, 0, tuning);
            }
            LockCause cause = jammed(qualityPermille, interferencePermille, effective,
                    tuning.holdThresholdPermille())
                    ? LockCause.INTERFERENCE
                    : LockCause.QUALITY_FELL;
            LockState next = LockLifecycle.next(LockState.DEGRADED, cause).orElseThrow();
            return new LockStep(cause, new LockCycle(next, 1000, grace, tuning.reacquireWindowTicks()));
        }
        LockCause cause = jammed(qualityPermille, interferencePermille, effective,
                tuning.holdThresholdPermille())
                ? LockCause.INTERFERENCE
                : LockCause.QUALITY_FELL;
        return step(LockState.LOCKED, cause, 1000, tuning);
    }

    /**
     * Whether electronic warfare is what put this tick below the threshold.
     *
     * <p>Not "is a jammer running" — a jammer that changes nothing is the reason for nothing.
     */
    private static boolean jammed(
            int qualityPermille, int interferencePermille, int effective, int threshold) {
        return interferencePermille > 0
                && qualityPermille >= threshold
                && effective < threshold;
    }

    /**
     * Applies a cause through the published table and rebuilds the cycle the destination implies.
     */
    private static LockStep step(LockState from, LockCause cause, int progress, LockTuning tuning) {
        LockState next = LockLifecycle.next(from, cause).orElseThrow(
                () -> new IllegalStateException(cause + " is not legal from " + from));
        LockCycle cycle = switch (next) {
            case ACQUIRING -> new LockCycle(
                    next, progress, tuning.graceTicks(), tuning.reacquireWindowTicks());
            case LOCKED -> new LockCycle(
                    next, 1000, tuning.graceTicks(), tuning.reacquireWindowTicks());
            case DEGRADED -> new LockCycle(
                    next, 1000, tuning.graceTicks(), tuning.reacquireWindowTicks());
            case BROKEN -> new LockCycle(next, 0, 0, tuning.reacquireWindowTicks());
            default -> new LockCycle(next, 0, 0, 0);
        };
        return new LockStep(cause, cycle);
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
