package dev.voidcraft.model.crew;

/**
 * One ship's crew scheduling figures (ADR-0112 D9).
 *
 * <p>Decision latency is the time from a task becoming available to an actor reserving it; starvation is how
 * long the oldest still-available task has waited. Both are what tell an operator whether the crew is too
 * small for the work, as distinct from the work being refused.
 *
 * @param actors enlisted actors
 * @param activeActors actors able to take work
 * @param liveTasks tasks that have not ended
 * @param openTasks tasks waiting for an actor
 * @param heldTasks tasks an actor holds
 * @param selections reservations made since start
 * @param meanSelectionLatencyTicks mean decision latency over the last {@code latencyWindow} selections
 * @param maxSelectionLatencyTicks the longest decision latency over the same window
 * @param oldestOpenAgeTicks how long the oldest open task has been waiting
 * @param dispatched actions dispatched since start
 * @param applied actions applied since start
 * @param refused actions refused or interrupted since start
 * @param refusedPosts posts refused because the board was full since start
 * @param deferredLastTick actors whose turn was deferred by the planning budget on the last tick
 */
public record CrewMetrics(
        int actors,
        int activeActors,
        int liveTasks,
        int openTasks,
        int heldTasks,
        long selections,
        long meanSelectionLatencyTicks,
        long maxSelectionLatencyTicks,
        long oldestOpenAgeTicks,
        long dispatched,
        long applied,
        long refused,
        long refusedPosts,
        int deferredLastTick) {
}
