package dev.voidcraft.model.crew;

/**
 * Why the crew framework decided what it did (ADR-0112 D8).
 *
 * <p>Every selection, refusal, reservation, result, retry, cancellation and idle state names one of these, so
 * "why is nobody fixing that conduit" and "why did the Helm hand set the throttle" are answered from the
 * journal rather than from a debugger. A reason is a closed value so a test can pin which one a case produces.
 */
public enum CrewReason {
    // Selection
    /** The task scored highest among those the actor could do. */
    HIGHEST_SCORE,
    /** The actor's current task was outranked by enough to give it up. */
    PREEMPTED_BY_HIGHER,
    // Rejection of a candidate for one actor
    /** The task needs a role the actor is not assigned. */
    ROLE_NOT_HELD,
    /** The task needs a tool the actor does not carry. */
    EQUIPMENT_MISSING,
    /** The task's location is known to be cut off. */
    UNREACHABLE,
    /** Another actor holds the task. */
    RESERVED_BY_OTHER,
    /** The task is waiting out a retry backoff. */
    WAITING_RETRY,
    // Idle and blocker states
    /** Nothing on the board the actor's roles cover. */
    NO_TASKS,
    /** Every task the actor's roles cover was rejected; see the rejections. */
    NO_ELIGIBLE_TASK,
    /** The actor is dead, disconnected, or otherwise suspended. */
    ACTOR_SUSPENDED,
    /** The actor's ship is not loaded; nothing is planned for it. */
    SHIP_UNLOADED,
    /** The per-tick planning budget ran out before this actor's turn; it is planned on a later tick. */
    PLANNING_DEFERRED,
    // Planning
    /** No station of the task's role exists on the ship. */
    NO_STATION,
    /** The actor's policy knows no action that does this task. */
    NO_ACTION_AVAILABLE,
    // Results
    /** The owning system applied the action. */
    APPLIED,
    /** The action was accepted and is still in progress. */
    IN_PROGRESS,
    /** The owning system refused the action; the outcome names its fault. */
    REFUSED,
    /** The action was interrupted after it started; the outcome names its fault. */
    INTERRUPTED,
    /** The action answered a task revision that has since changed. */
    STALE_RESULT,
    // Lifecycle of a task
    /** Its source no longer reports the work. */
    SOURCE_WITHDRAWN,
    /** Its source changed the work while an actor held it; it is planned again. */
    SOURCE_CHANGED,
    /** Its deadline passed. */
    DEADLINE_PASSED,
    /** Every retry was spent. */
    RETRIES_EXHAUSTED,
    /** Cancelled by whoever posted it. */
    ORDER_CANCELLED,
    /** The actor holding it lost the role it needed. */
    ASSIGNMENT_CHANGED,
    /** The actor holding it died, disconnected, or was dismissed. */
    ACTOR_LOST,
    /** The actor held it too long without progress. */
    RESERVATION_EXPIRED,
    /** A station the actor was using was given to a crew member who sat down at it. */
    STATION_YIELDED,
    /** Restored after a restart or a ship reload; whatever was in flight was not. */
    RECOVERED,
    /** Stored but not restored: its identity or source is already live, or the crew or board is full. */
    NOT_RESTORED,
    /** The board for this ship is full; the post was refused rather than evicting held work. */
    BOARD_FULL
}
