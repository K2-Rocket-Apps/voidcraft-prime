package dev.voidcraft.bootstrap.cascade;

import java.util.Arrays;
import java.util.Objects;

/**
 * Per-phase wall-clock timing for {@link CascadeHarness#step}, for Issue #31 §9's tick phases.
 *
 * <p>The harness calls {@link #startTick} as the tick opens, {@link #enter} at each ADR-0002 phase
 * boundary, and {@link #endTick} once the tick is over. Each {@code enter} closes the span that was
 * open and opens the next at the same instant, so the spans are contiguous and every nanosecond
 * between the first {@code enter} and the {@code endTick} is charged to exactly one phase.
 *
 * <p><b>Contiguity is why the timings alone cannot prove the breakdown is complete.</b> Delete one
 * {@code enter} call and its phase does not go missing from the total — the phase before it simply
 * absorbs the time, and the sum is unchanged. What catches that is {@link #entries}, which counts
 * how many times each phase was opened: an un-wrapped phase reports zero entries while its
 * neighbour reports the same total as before. {@link #chargedNanos} against {@link #windowNanos}
 * catches the other failure — work inside the tick but outside every span — which the entry count
 * cannot see. Both are exact and neither depends on the host's clock granularity.
 *
 * <p>A phase may be entered more than once in a tick; the spans accumulate, the entry count rises,
 * and the tick still contributes one sample per phase. That matters because ADR-0002's P8 is two
 * spans in the harness — the commits, then the classification of the cells those commits dirtied —
 * and a profiler that kept only the last span would silently drop one of them.
 *
 * <p>Samples are held in a flat {@code long[]} per phase and the accumulator is a {@code long[]}
 * indexed by ordinal, so recording a tick allocates nothing until the arrays grow. Not thread-safe,
 * and deliberately so: the game thread is the only caller, and a lock in this position would be
 * timing its own contention.
 */
final class CascadePhaseProfiler {

    private static final CascadePhase[] PHASES = CascadePhase.values();

    /**
     * Ticks the sample arrays hold before they are grown.
     *
     * <p>Deliberately below the 400 ticks the profiled case runs, so {@link #grow} is exercised by
     * the suite rather than being the one untested path in the class that produces the numbers.
     */
    private static final int INITIAL_CAPACITY = 64;

    /** Nanoseconds charged to each phase so far this tick, indexed by ordinal. */
    private final long[] thisTick = new long[PHASES.length];

    /** Times each phase has been opened across every recorded tick, indexed by ordinal. */
    private final long[] entries = new long[PHASES.length];

    /** One completed tick's charge per phase, indexed by ordinal then by tick. */
    private long[][] samples = new long[PHASES.length][INITIAL_CAPACITY];

    private int ticks;
    private int capacity = INITIAL_CAPACITY;
    private CascadePhase open;
    private long openedAtNanos;
    private long tickOpenedAtNanos;
    private boolean tickOpen;
    private long windowNanos;
    private long chargedNanos;

    /**
     * Opens a tick, discarding any span left open by a tick that did not finish.
     *
     * <p>Without this, a {@code step} that threw after entering P5 would leave P5 open, and the
     * next tick's first {@code enter} would charge it everything in between — the exception
     * handling, and whatever the fixture did before stepping again. Silent corruption of a number
     * is worse than a gap in it, so the span is dropped rather than attributed.
     */
    void startTick() {
        open = null;
        tickOpen = false;
    }

    /**
     * Closes whichever phase is open and opens {@code phase}.
     *
     * @param phase the phase about to run
     */
    void enter(CascadePhase phase) {
        Objects.requireNonNull(phase, "phase");
        long now = System.nanoTime();
        closeOpenSpan(now);
        if (!tickOpen) {
            tickOpenedAtNanos = now;
            tickOpen = true;
        }
        entries[phase.ordinal()]++;
        open = phase;
        openedAtNanos = now;
    }

    /** Closes the open phase and commits this tick's spans as one sample per phase. */
    void endTick() {
        long now = System.nanoTime();
        closeOpenSpan(now);
        if (tickOpen) {
            windowNanos += now - tickOpenedAtNanos;
            tickOpen = false;
        }
        if (ticks == capacity) {
            grow();
        }
        for (int phase = 0; phase < PHASES.length; phase++) {
            samples[phase][ticks] = thisTick[phase];
            chargedNanos += thisTick[phase];
            thisTick[phase] = 0L;
        }
        ticks++;
    }

    /** How many complete ticks have been recorded. */
    int ticks() {
        return ticks;
    }

    /**
     * How many times one phase was opened across every recorded tick.
     *
     * <p>Zero for a phase the harness never wrapped, and exactly {@link #ticks} for one it wrapped
     * once per tick. This is the coverage check the timings cannot make, and it holds whatever the
     * host's clock resolution is.
     *
     * @param phase the phase
     * @return the entry count
     */
    long entries(CascadePhase phase) {
        Objects.requireNonNull(phase, "phase");
        return entries[phase.ordinal()];
    }

    /**
     * Nanoseconds between the first {@code enter} and the {@code endTick} of every recorded tick.
     *
     * @return the summed profiled window
     */
    long windowNanos() {
        return windowNanos;
    }

    /**
     * Nanoseconds actually charged to a phase across every recorded tick.
     *
     * <p>Equal to {@link #windowNanos} when the spans tile the window, and below it when work runs
     * inside a tick but outside every span. Summed rather than taken per percentile, because the
     * question is coverage rather than distribution.
     *
     * @return the summed charge
     */
    long chargedNanos() {
        return chargedNanos;
    }

    /**
     * Percentiles for one phase across every recorded tick.
     *
     * @param phase the phase
     * @return its percentiles
     * @throws IllegalStateException when no tick has been recorded
     */
    CascadePercentiles percentiles(CascadePhase phase) {
        Objects.requireNonNull(phase, "phase");
        if (ticks == 0) {
            throw new IllegalStateException("no tick has been profiled yet");
        }
        return CascadePercentiles.of(Arrays.copyOf(samples[phase.ordinal()], ticks));
    }

    /**
     * The phases' medians added together.
     *
     * <p>This is not the median of the summed tick — medians do not add — and it is not offered as
     * one. It is reported so the breakdown's shares have a denominator, and it sits systematically
     * below the median whole tick for exactly that reason.
     *
     * @return the sum of every phase's p50, in nanoseconds
     */
    long summedP50Nanos() {
        long summed = 0L;
        for (CascadePhase phase : PHASES) {
            summed += percentiles(phase).p50();
        }
        return summed;
    }

    private void closeOpenSpan(long now) {
        if (open != null) {
            thisTick[open.ordinal()] += now - openedAtNanos;
            open = null;
        }
    }

    private void grow() {
        capacity *= 2;
        long[][] grown = new long[PHASES.length][];
        for (int phase = 0; phase < PHASES.length; phase++) {
            grown[phase] = Arrays.copyOf(samples[phase], capacity);
        }
        samples = grown;
    }
}
