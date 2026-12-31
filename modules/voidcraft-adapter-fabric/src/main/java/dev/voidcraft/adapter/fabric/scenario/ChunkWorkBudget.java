package dev.voidcraft.adapter.fabric.scenario;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * A share of each server tick for running the chunk system's main-thread work on demand (Fault 3 of the 2026-12-28
 * far-ship gallery). Every caller in one tick draws on the same share, so however many builds wait on chunks the tick
 * grows by at most the budget, and a task already running finishes: a task is never cut short, only not started.
 *
 * <p>Minecraft's chunk priority sorter hands the main thread one chunk's step at a time and delivers the next only
 * after the last has run, by way of a worker thread, about 0.1 to 0.4 ms later. Vanilla runs those steps between ticks
 * only while the server is ahead of its schedule ({@code MinecraftServer.haveTime()}); behind it, it stops at the first
 * empty poll, which is about one chunk a tick. So within the share this waits for the next step to arrive, and stops
 * early only once what the caller waits for has finished.
 *
 * <p>Pure bookkeeping over a clock, so a test can run it with no server. Server thread only.
 */
final class ChunkWorkBudget {

    /** How long one wait for the next step lasts before polling again: a fraction of one sorter round trip. */
    static final long PAUSE_NANOS = 50_000L;

    private final long nanosPerTick;
    private final LongSupplier clock;
    private final LongConsumer pause;
    private long tick = Long.MIN_VALUE;
    private long spent;

    /**
     * @param nanosPerTick the share of one tick
     * @param clock nanoseconds
     * @param pause waits about this many nanoseconds
     */
    ChunkWorkBudget(long nanosPerTick, LongSupplier clock, LongConsumer pause) {
        if (nanosPerTick <= 0) {
            throw new IllegalArgumentException("nanosPerTick must be positive");
        }
        this.nanosPerTick = nanosPerTick;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pause = Objects.requireNonNull(pause, "pause");
    }

    /**
     * Runs tasks as they arrive until what the caller waits for has finished or this tick's share is spent, waiting
     * between them when the next has not arrived yet.
     *
     * @param serverTick the server tick, which renews the share when it changes
     * @param task runs one task; false when there was none
     * @param finished whether what the caller waits for is done
     * @return how many tasks ran
     */
    int spend(long serverTick, BooleanSupplier task, BooleanSupplier finished) {
        if (serverTick != tick) {
            tick = serverTick;
            spent = 0;
        }
        int ran = 0;
        long started = clock.getAsLong();
        long elapsed = 0;
        while (spent + elapsed < nanosPerTick && !finished.getAsBoolean()) {
            if (task.getAsBoolean()) {
                ran++;
            } else {
                pause.accept(Math.min(PAUSE_NANOS, nanosPerTick - spent - elapsed));
            }
            elapsed = clock.getAsLong() - started;
        }
        spent += Math.max(0, elapsed);
        return ran;
    }

    /**
     * Waits about {@code nanos} by spinning. {@code LockSupport.parkNanos} below a millisecond sleeps a millisecond or
     * more on Windows, which would overrun a share of a few milliseconds; a spin is the same on every platform, and is
     * bounded by the share.
     *
     * @param nanos how long
     */
    static void spin(long nanos) {
        long end = System.nanoTime() + nanos;
        while (System.nanoTime() - end < 0) {
            Thread.onSpinWait();
        }
    }
}
