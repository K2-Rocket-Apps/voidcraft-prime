package dev.voidcraft.model.crew;

/**
 * Whether an actor can get to a task's location (ADR-0112 D4).
 *
 * <p>Voidcraft has no moving-ship pathfinding yet (Issue #45), so most tasks are {@link #UNKNOWN}. The value
 * is carried anyway: a producer that already knows a room is sealed off says {@link #BLOCKED}, the scheduler
 * refuses blocked work by name, and a pathfinder can later fill the same field without changing the contract.
 */
public enum CrewReachability {
    /** A route is known. */
    REACHABLE,
    /** Nobody has worked it out. Eligible, but ranked below known-reachable work. */
    UNKNOWN,
    /** Known to be cut off; the task is not offered to anyone until that changes. */
    BLOCKED
}
