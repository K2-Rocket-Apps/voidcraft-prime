package dev.voidcraft.model.crew;

import java.util.Objects;

/**
 * What the system that owns an action answered about it (ADR-0112 D5).
 *
 * <p>The answer is the owning system's, never the crew framework's: a station command's acknowledgement from
 * the pipeline, or a repair result from the repair system. {@code fault} carries that system's own name for a
 * refusal ({@code NO_CONTROL_LEASE}, {@code OUT_OF_RANGE}, {@code MATERIAL_MISSING}), so a diagnostic says
 * exactly what a player at the console would have been told.
 *
 * @param reason one of {@link CrewReason#APPLIED}, {@link CrewReason#IN_PROGRESS}, {@link CrewReason#REFUSED},
 *     {@link CrewReason#INTERRUPTED} or {@link CrewReason#STALE_RESULT}
 * @param fault the owning system's fault name, empty for an applied or in-progress action
 * @param retryable whether trying the same task again later can succeed
 * @param tick the tick the answer was given
 */
public record CrewOutcome(CrewReason reason, String fault, boolean retryable, long tick) {

    public CrewOutcome {
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(fault, "fault");
        switch (reason) {
            case APPLIED, IN_PROGRESS -> {
                if (!fault.isEmpty()) {
                    throw new IllegalArgumentException(reason + " carries no fault");
                }
            }
            case REFUSED, INTERRUPTED, STALE_RESULT -> {
                if (fault.isEmpty()) {
                    throw new IllegalArgumentException(reason + " must name the fault");
                }
            }
            default -> throw new IllegalArgumentException(reason + " is not an action outcome");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative");
        }
    }

    /** @param tick the tick @return an applied outcome */
    public static CrewOutcome applied(long tick) {
        return new CrewOutcome(CrewReason.APPLIED, "", false, tick);
    }

    /** @param tick the tick @return an accepted, unfinished outcome */
    public static CrewOutcome inProgress(long tick) {
        return new CrewOutcome(CrewReason.IN_PROGRESS, "", false, tick);
    }

    /**
     * @param fault the owning system's fault name
     * @param retryable whether a later try can succeed
     * @param tick the tick
     * @return a refusal
     */
    public static CrewOutcome refused(String fault, boolean retryable, long tick) {
        return new CrewOutcome(CrewReason.REFUSED, fault, retryable, tick);
    }

    /**
     * @param fault the owning system's fault name
     * @param retryable whether a later try can succeed
     * @param tick the tick
     * @return an interruption
     */
    public static CrewOutcome interrupted(String fault, boolean retryable, long tick) {
        return new CrewOutcome(CrewReason.INTERRUPTED, fault, retryable, tick);
    }

    /** @return true when the action finished and its effect is committed */
    public boolean applied() {
        return reason == CrewReason.APPLIED;
    }

    /** @return true when the action is still running */
    public boolean pending() {
        return reason == CrewReason.IN_PROGRESS;
    }

    @Override
    public String toString() {
        return fault.isEmpty() ? reason.name() : reason + " " + fault + (retryable ? " (retryable)" : " (final)");
    }
}
