package dev.voidcraft.model.crew;

import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The crew task state machine (ADR-0112 D3).
 *
 * <pre>
 *   OPEN ──reserve──▶ RESERVED ──dispatch──▶ EXECUTING ──applied──▶ COMPLETED
 *    ▲  ◀──release/preempt/replan──┘  ▲          │ └──refused, retryable──▶ WAITING_RETRY ──backoff──▶ OPEN
 *    │                                └─replan───┘ └──refused, final / retries spent──▶ FAILED
 *    └── any live state ──source withdrew / deadline / cancelled──▶ CANCELLED
 * </pre>
 *
 * <p>The transitions are a table rather than scattered checks so a test can pin it, and so a persisted state
 * is either one of these or refused.
 */
public enum CrewTaskState {
    /** Waiting for an actor. */
    OPEN,
    /** One actor holds it and is planning its next action. */
    RESERVED,
    /** One actor holds it and an action is in flight. */
    EXECUTING,
    /** The last action was refused for a reason that may pass; offered again after a backoff. */
    WAITING_RETRY,
    /** Done: the action that finished it was applied by the system that owns the outcome. */
    COMPLETED,
    /** Given up: a final refusal, or every retry spent. */
    FAILED,
    /** Withdrawn: the source no longer needs it, its deadline passed, or it was cancelled. */
    CANCELLED;

    private static final Map<CrewTaskState, Set<CrewTaskState>> NEXT = Map.of(
            OPEN, EnumSet.of(RESERVED, CANCELLED),
            RESERVED, EnumSet.of(EXECUTING, OPEN, WAITING_RETRY, CANCELLED),
            EXECUTING, EnumSet.of(COMPLETED, WAITING_RETRY, FAILED, RESERVED, OPEN, CANCELLED),
            WAITING_RETRY, EnumSet.of(OPEN, FAILED, CANCELLED),
            COMPLETED, EnumSet.noneOf(CrewTaskState.class),
            FAILED, EnumSet.noneOf(CrewTaskState.class),
            CANCELLED, EnumSet.noneOf(CrewTaskState.class));

    /**
     * Whether this state may move to another.
     *
     * @param next the proposed state
     * @return true when the table allows it
     */
    public boolean canMoveTo(CrewTaskState next) {
        return NEXT.get(this).contains(Objects.requireNonNull(next, "next"));
    }

    /** @return true for a state no transition leaves */
    public boolean terminal() {
        return NEXT.get(this).isEmpty();
    }

    /** @return true while an actor holds the task */
    public boolean held() {
        return this == RESERVED || this == EXECUTING;
    }
}
