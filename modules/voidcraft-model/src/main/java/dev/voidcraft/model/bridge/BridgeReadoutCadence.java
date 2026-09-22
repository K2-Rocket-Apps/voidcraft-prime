package dev.voidcraft.model.bridge;

/**
 * How often one seat's bridge readout may be republished, and at what precision a change counts.
 *
 * <p>Issue #110 names the risk this exists to answer: a console's own state changes most ticks — a
 * velocity readout always does — so a change-only channel with no cadence of its own is a per-tick
 * stream wearing a change-only label. Two rules together bound it. The interval gate caps how often
 * one observer/ship pair may be published at all; the display quanta decide what counts as a
 * change, and they are the precision a console actually draws rather than the precision the
 * simulation carries.
 *
 * <p>The quanta are deliberately the ones {@code BridgeStatusSourceImpl} already encodes into the
 * vanilla console arrays — centimetres per second, and whole seconds of lease — so the Voidcraft
 * wire and the block-entity path cannot disagree about whether something changed.
 */
public final class BridgeReadoutCadence {

    /**
     * The fewest ticks between two publications to the same observer and ship.
     *
     * <p>Four ticks is five updates a second: faster than a reader can follow a changing number,
     * and slow enough that a ship under continuous acceleration costs five packets a second rather
     * than twenty.
     */
    public static final int MIN_PUBLISH_INTERVAL_TICKS = 4;

    /**
     * How often a Science report that has only aged is re-sent (Issue #162): once a second. A report
     * whose contacts have only aged, re-observed or drifted in confidence carries nothing a crew acts
     * on sooner, and re-sending it every tick was several times ADR-0003's per-observer budget.
     */
    public static final int SCIENCE_DRIFT_REFRESH_TICKS = 20;

    /** Linear velocity is compared in centimetres per second. */
    public static final double LINEAR_VELOCITY_QUANTA_PER_METRE = 100.0;

    /** Angular velocity is compared in centiradians per second. */
    public static final double ANGULAR_VELOCITY_QUANTA_PER_RADIAN = 100.0;

    /** A residual force or torque is compared in whole newtons and newton-metres. */
    public static final double WRENCH_QUANTA_PER_UNIT = 1.0;

    /** A lease countdown is compared in whole seconds. */
    public static final long LEASE_REMAINING_QUANTUM_TICKS = 20L;

    /**
     * What a non-finite sample quantises to.
     *
     * <p>A sentinel rather than {@code Math.round}'s zero, so a {@code NaN} reading is never
     * mistaken for a stationary one. Two consecutive non-finite readings compare equal, so a
     * simulation fault is published once and does not then republish every interval.
     */
    public static final long NON_FINITE_QUANTUM = Long.MIN_VALUE;

    private BridgeReadoutCadence() {
    }

    /**
     * Whether enough ticks have passed since a pair was last published to publish it again.
     *
     * <p>A tick that went backwards — a restart, a test clock, a runtime that re-based its counter
     * — publishes rather than waits, for the reason {@code ThrusterPlumeCoordinator} states: a gate
     * that waits for a clock to climb back past where it was never opens on a fresh runtime.
     *
     * @param lastPublishedTick the tick the pair was last published on
     * @param tick the current tick
     * @return whether the interval gate is open
     */
    public static boolean pastInterval(long lastPublishedTick, long tick) {
        long since = tick - lastPublishedTick;
        return since < 0L || since >= MIN_PUBLISH_INTERVAL_TICKS;
    }

    /**
     * One metres-per-second component at the precision a console shows it.
     *
     * @param metresPerSecond the simulation value
     * @return the quantised value
     */
    public static long linearQuantum(double metresPerSecond) {
        return quantise(metresPerSecond, LINEAR_VELOCITY_QUANTA_PER_METRE);
    }

    /**
     * One radians-per-second component at the precision a console shows it.
     *
     * @param radiansPerSecond the simulation value
     * @return the quantised value
     */
    public static long angularQuantum(double radiansPerSecond) {
        return quantise(radiansPerSecond, ANGULAR_VELOCITY_QUANTA_PER_RADIAN);
    }

    /**
     * One residual force or torque component at the precision a console shows it.
     *
     * @param unit the simulation value, in newtons or newton-metres
     * @return the quantised value
     */
    public static long wrenchQuantum(double unit) {
        return quantise(unit, WRENCH_QUANTA_PER_UNIT);
    }

    /**
     * A lease countdown at the precision a console shows it.
     *
     * @param remainingTicks ticks until the lease lapses, not negative
     * @return whole seconds remaining
     */
    public static long leaseQuantum(long remainingTicks) {
        return remainingTicks / LEASE_REMAINING_QUANTUM_TICKS;
    }

    private static long quantise(double value, double perUnit) {
        return Double.isFinite(value) ? Math.round(value * perUnit) : NON_FINITE_QUANTUM;
    }
}
