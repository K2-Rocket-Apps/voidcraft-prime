package dev.voidcraft.domain.sensor;

/**
 * How much work one sweep may do in one tick.
 *
 * <p>Every field is a hard ceiling rather than a target, and the sweep visits ships round-robin so
 * that a server with more ships than {@link #shipsPerTick} serves all of them more slowly rather
 * than serving some of them never. That is the architecture rule's "bounded budgets and measured
 * degradation" applied to the one subsystem whose natural implementation is a loop over every ship
 * times every other ship.
 *
 * @param shipsPerTick how many ships may sweep in one tick, positive
 * @param candidatesPerShip how many candidates one ship's sweep may consider, positive
 * @param occluderChecksPerCandidate how many hulls may be tested for blocking one line of sight
 * @param analysedTargetsPerObserver how many analysed targets one observer may hold, positive
 */
public record SensorSweepBudget(
        int shipsPerTick,
        int candidatesPerShip,
        int occluderChecksPerCandidate,
        int analysedTargetsPerObserver) {

    /**
     * The budget this issue ships: four hulls a tick, eight candidates each, and a line of sight
     * tested against at most eight blockers.
     *
     * <p>Four ships a tick is one full pass over a sixteen-hull engagement every four ticks, which
     * is well inside the fastest array's ten-tick revisit — so the budget degrades cadence only
     * once an engagement is larger than the sensors could keep up with anyway.
     */
    public static final SensorSweepBudget DEFAULT = new SensorSweepBudget(4, 8, 8, 12);

    public SensorSweepBudget {
        requirePositive(shipsPerTick, "shipsPerTick");
        requirePositive(candidatesPerShip, "candidatesPerShip");
        requirePositive(occluderChecksPerCandidate, "occluderChecksPerCandidate");
        requirePositive(analysedTargetsPerObserver, "analysedTargetsPerObserver");
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
