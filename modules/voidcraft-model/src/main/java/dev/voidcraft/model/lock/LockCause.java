package dev.voidcraft.model.lock;

/**
 * Why a lock changed state.
 *
 * <p>Every transition names one of these, and the cause is the diagnostic. "The lock broke" and
 * "the lock broke because something is jamming us" look identical on a display and have nothing
 * else in common, so Issue #36's requirement that diagnostics explain known lock and electronic
 * warfare factors is discharged by naming the cause rather than by inventing a second explanation
 * channel beside it.
 *
 * <p>{@link #INTERFERENCE} says the dominant contributor this tick was electronic warfare rather
 * than range, aspect, or age. That an operator can tell the two apart is deliberate and is not a
 * leak: a real electronic warfare suite knows it is being jammed. What it must not learn is who is
 * jamming, from where, with what, or how hard — none of which any cause carries.
 */
public enum LockCause {

    /** A seat designated this target, opening a lock. */
    DESIGNATED,

    /** Another tick of acquisition: progress moved, or stalled, without converting. */
    PROGRESS,

    /** Acquisition progress reached its threshold and the lock converted. */
    ACQUIRED,

    /** Quality stayed at or above the hold threshold. */
    SUSTAINED,

    /** Quality fell below the hold threshold. */
    QUALITY_FELL,

    /** Quality returned to the hold threshold from a degraded lock. */
    QUALITY_RECOVERED,

    /** Electronic warfare was the dominant reason quality fell this tick. */
    INTERFERENCE,

    /** Quality collapsed below the break threshold outright. */
    SIGNAL_LOST,

    /** A degraded lock ran out its grace clock. */
    GRACE_EXPIRED,

    /** The observer's contact stopped being plotted, so there is nothing to lock. */
    KNOWLEDGE_LOST,

    /** A broken lock was held another tick inside its reacquisition window. */
    RETAINED,

    /** A broken lock's target came back well enough to start acquiring again. */
    REACQUIRED,

    /** A broken lock outlived its reacquisition window. */
    EXPIRED,

    /** The target ship left the world or ceased to exist. */
    TARGET_GONE,

    /** A full seat evicted this lock outright to make room for a new designation. */
    RELEASED_BY_CREW,

    /** The seat's session ended. */
    OBSERVER_RETIRED,

    /**
     * The seat cleared or changed its designation, so a retained lock stopped being fed.
     *
     * <p>Distinct from {@link #SIGNAL_LOST}: both collapse a retained lock to {@link LockState#BROKEN}
     * with quality zero, but this one is a deliberate release rather than a real loss, and a crew
     * told the two apart is Issue #182's whole point. Unlike {@link #RELEASED_BY_CREW}, the lock is
     * not gone — it is retained for its reacquisition window exactly as a real loss would be.
     */
    UNDESIGNATED
}
