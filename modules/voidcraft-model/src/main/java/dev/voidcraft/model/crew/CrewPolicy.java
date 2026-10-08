package dev.voidcraft.model.crew;

/**
 * The crew scheduler's configuration (ADR-0112 D4, D9).
 *
 * <p>Every bound the scheduler works within is here, so a test can tighten one and watch it bite and an
 * operator can see why work waited. The score a candidate earns is
 * {@code urgencyWeight·urgency + consequenceWeight·consequence + deadline pressure + aging − unknown-route
 * penalty}; ties between tasks break on task id, and between actors the one woken first is planned first, so the
 * same inputs always give the same assignment.
 *
 * @param maxTasksPerShip the most live tasks one ship's board holds; a post beyond it is refused by name
 * @param maxActorsPerShip the most actors one ship may enlist
 * @param actorsPlannedPerTick the most actors planned in one tick, server-wide; the rest wait their turn
 * @param candidatesPerActor the most takeable candidates scored per actor per index; with the walk bound
 *     ({@code CrewSystem}'s scan factor) bounds one actor's planning
 * @param reservationTicks how long a reservation lasts without progress
 * @param preemption whether a held task may be given up for a better one
 * @param preemptionMargin how much better, in score, a candidate must be to preempt
 * @param urgencyWeight the urgency weight
 * @param consequenceWeight the consequence weight
 * @param deadlineWindowTicks within how many ticks of its deadline a task starts earning deadline pressure
 * @param deadlineWeight the most deadline pressure a task can earn
 * @param agingTicks how many ticks of waiting earn one point of aging
 * @param maxAging the most aging a task can earn; this is what stops low-priority work starving forever
 * @param unknownReachabilityPenalty what an unknown route costs a candidate
 * @param maxAttempts how many refused or interrupted actions a task survives
 * @param retryBaseTicks the first retry backoff
 * @param retryMaxTicks the longest retry backoff
 * @param journalPerShip how many decisions each ship's journal keeps
 */
public record CrewPolicy(
        int maxTasksPerShip,
        int maxActorsPerShip,
        int actorsPlannedPerTick,
        int candidatesPerActor,
        int reservationTicks,
        boolean preemption,
        int preemptionMargin,
        int urgencyWeight,
        int consequenceWeight,
        int deadlineWindowTicks,
        int deadlineWeight,
        int agingTicks,
        int maxAging,
        int unknownReachabilityPenalty,
        int maxAttempts,
        int retryBaseTicks,
        int retryMaxTicks,
        int journalPerShip) {

    public CrewPolicy {
        positive(maxTasksPerShip, "maxTasksPerShip");
        positive(maxActorsPerShip, "maxActorsPerShip");
        positive(actorsPlannedPerTick, "actorsPlannedPerTick");
        positive(candidatesPerActor, "candidatesPerActor");
        positive(reservationTicks, "reservationTicks");
        notNegative(preemptionMargin, "preemptionMargin");
        notNegative(urgencyWeight, "urgencyWeight");
        notNegative(consequenceWeight, "consequenceWeight");
        positive(deadlineWindowTicks, "deadlineWindowTicks");
        notNegative(deadlineWeight, "deadlineWeight");
        positive(agingTicks, "agingTicks");
        notNegative(maxAging, "maxAging");
        notNegative(unknownReachabilityPenalty, "unknownReachabilityPenalty");
        positive(maxAttempts, "maxAttempts");
        positive(retryBaseTicks, "retryBaseTicks");
        if (retryMaxTicks < retryBaseTicks) {
            throw new IllegalArgumentException("retryMaxTicks must be at least retryBaseTicks");
        }
        positive(journalPerShip, "journalPerShip");
    }

    /**
     * The shipped balance: a crew of up to 32 per ship, 256 live tasks, sixteen actors planned a tick.
     *
     * <p>Aging of one point per 20 ticks capped at 1,500 means the least urgent task overtakes a fresh one of
     * the highest priority after about 75 seconds of waiting; nothing waits forever while anyone is free.
     *
     * @return the standard policy
     */
    public static CrewPolicy standard() {
        return new CrewPolicy(256, 32, 16, 16, 200, true, 250, 1, 1, 400, 1_000, 20, 1_500, 200, 5, 20, 400, 64);
    }

    /**
     * @param enabled whether held work may be preempted
     * @return this policy with preemption switched
     */
    public CrewPolicy withPreemption(boolean enabled) {
        return new CrewPolicy(maxTasksPerShip, maxActorsPerShip, actorsPlannedPerTick, candidatesPerActor,
                reservationTicks, enabled, preemptionMargin, urgencyWeight, consequenceWeight, deadlineWindowTicks,
                deadlineWeight, agingTicks, maxAging, unknownReachabilityPenalty, maxAttempts, retryBaseTicks,
                retryMaxTicks, journalPerShip);
    }

    /**
     * @param perTick the planning budget
     * @return this policy with that budget
     */
    public CrewPolicy withActorsPlannedPerTick(int perTick) {
        return new CrewPolicy(maxTasksPerShip, maxActorsPerShip, perTick, candidatesPerActor, reservationTicks,
                preemption, preemptionMargin, urgencyWeight, consequenceWeight, deadlineWindowTicks, deadlineWeight,
                agingTicks, maxAging, unknownReachabilityPenalty, maxAttempts, retryBaseTicks, retryMaxTicks,
                journalPerShip);
    }

    /**
     * @param tasks the board size
     * @param actors the crew size
     * @return this policy with those capacities
     */
    public CrewPolicy withCapacity(int tasks, int actors) {
        return new CrewPolicy(tasks, actors, actorsPlannedPerTick, candidatesPerActor, reservationTicks,
                preemption, preemptionMargin, urgencyWeight, consequenceWeight, deadlineWindowTicks, deadlineWeight,
                agingTicks, maxAging, unknownReachabilityPenalty, maxAttempts, retryBaseTicks, retryMaxTicks,
                journalPerShip);
    }

    /**
     * @param ticksPerPoint how many ticks of waiting earn one point
     * @param cap the most aging a task can earn
     * @return this policy with that aging
     */
    public CrewPolicy withAging(int ticksPerPoint, int cap) {
        return new CrewPolicy(maxTasksPerShip, maxActorsPerShip, actorsPlannedPerTick, candidatesPerActor,
                reservationTicks, preemption, preemptionMargin, urgencyWeight, consequenceWeight, deadlineWindowTicks,
                deadlineWeight, ticksPerPoint, cap, unknownReachabilityPenalty, maxAttempts, retryBaseTicks,
                retryMaxTicks, journalPerShip);
    }

    /**
     * The backoff before a task that has been refused {@code attempts} times is offered again.
     *
     * @param attempts refusals so far, at least one
     * @return the backoff in ticks, doubling to {@link #retryMaxTicks}
     */
    public int backoffTicks(int attempts) {
        int shift = Math.min(Math.max(attempts - 1, 0), 20);
        long ticks = (long) retryBaseTicks << shift;
        return (int) Math.min(ticks, retryMaxTicks);
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }

    private static void notNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }
}
