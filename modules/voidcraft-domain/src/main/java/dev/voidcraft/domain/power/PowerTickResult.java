package dev.voidcraft.domain.power;

/**
 * One P4 pump's bounded metrics. Counters are for this call only except where named retained.
 *
 * @param examinedDirty dirty ships examined
 * @param syncVisits game-thread BFS visits
 * @param jobsSubmitted async jobs accepted
 * @param jobsRejected queue overload or missing executor
 * @param published successful publications
 * @param staleRejections results that did not match the live key
 * @param cancelledRejections cancelled or unloaded results
 * @param returnedObligations dirty ships still pending after the pump
 */
public record PowerTickResult(
        int examinedDirty,
        int syncVisits,
        int jobsSubmitted,
        int jobsRejected,
        int published,
        int staleRejections,
        int cancelledRejections,
        int returnedObligations) {}
