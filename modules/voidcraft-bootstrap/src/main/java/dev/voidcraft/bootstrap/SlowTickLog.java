package dev.voidcraft.bootstrap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * One log line for every whole server tick longer than a limit, naming where its time went: Voidcraft's start-of-tick
 * work, the time before the first level, each level's own tick (vanilla's chunk, entity and block entity ticks, chunk
 * unloading and everything a mod does inside it), the time after the last level, and Voidcraft's end-of-tick work.
 * An autosave in the tick is split into its parts ({@link #reached}): the players, then for each level its saved data
 * (Valkyrien Skies' ship data among them), its chunks and its entities, then {@code level.dat}.
 * The phases add up to the tick. Off unless {@code -Dvoidcraft.slowTickLog=<ms>} is given; a measuring run matches its
 * lines to a flight recording by their time. Server thread only.
 */
final class SlowTickLog {

    /** The system property that switches it on, in whole milliseconds. */
    static final String PROPERTY = "voidcraft.slowTickLog";

    private final long limitNanos;
    private final LongSupplier clock;
    private final Consumer<String> out;
    private final List<String> names = new ArrayList<>();
    private final List<Long> spans = new ArrayList<>();
    private boolean started;
    private long tickStart;
    private long mark;
    private String level;
    private boolean saved;

    /**
     * @param limitMillis a tick longer than this is logged
     * @param clock nanoseconds
     * @param out where a line goes
     */
    SlowTickLog(long limitMillis, LongSupplier clock, Consumer<String> out) {
        if (limitMillis < 0) {
            throw new IllegalArgumentException("limit must not be negative: " + limitMillis);
        }
        this.limitNanos = limitMillis * 1_000_000L;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.out = Objects.requireNonNull(out, "out");
    }

    /** @return the log the system property asks for, or {@code null} when it asks for none or is not a number */
    static SlowTickLog fromProperty(Consumer<String> out) {
        String value = System.getProperty(PROPERTY);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new SlowTickLog(Long.parseLong(value.trim()), System::nanoTime, out);
        } catch (IllegalArgumentException notALimit) {
            out.accept("-D" + PROPERTY + "=" + value
                    + " is not a whole number of milliseconds; no slow tick is logged");
            return null;
        }
    }

    void serverTickStarted() {
        names.clear();
        spans.clear();
        started = true;
        saved = false;
        tickStart = clock.getAsLong();
        mark = tickStart;
    }

    void voidcraftStartDone() {
        phase("voidcraft-start");
    }

    void levelStarted(String dimension) {
        if (!started) {
            return;
        }
        if (names.size() == 1) {
            phase("before-levels");
        } else {
            phase("between-levels");
        }
        level = dimension;
    }

    void levelEnded(String dimension) {
        if (started && dimension.equals(level)) {
            phase(dimension);
            level = null;
        }
    }

    /**
     * Ends a named part of the save inside the tick ({@code SavePhases}): the time since the last mark is that part's.
     * Outside a tick (save-all, shutdown) it is ignored.
     *
     * @param name the part that has just ended
     */
    void reached(String name) {
        if (started) {
            phase(name);
            saved = true;
        }
    }

    void voidcraftEndStarted() {
        phase(saved ? "after-save" : "after-levels");
    }

    /**
     * @param tick the server's tick count
     * @param gcMillis garbage collection during the tick
     * @param cpuNanos the server thread's processor time during the tick, below zero when unknown
     */
    void serverTickEnded(long tick, long gcMillis, long cpuNanos) {
        if (!started) {
            return;
        }
        phase("voidcraft-end");
        started = false;
        long whole = mark - tickStart;
        if (whole <= limitNanos) {
            return;
        }
        StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "slow tick %d: %.1f ms (cpu %s, gc %d)", tick,
                whole / 1.0e6, cpuNanos < 0 ? "?" : String.format(Locale.ROOT, "%.1f", cpuNanos / 1.0e6), gcMillis));
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).equals("between-levels") && spans.get(i) < 50_000L) {
                continue;
            }
            line.append(i == 0 ? " " : ", ").append(names.get(i))
                    .append(String.format(Locale.ROOT, " %.1f", spans.get(i) / 1.0e6));
        }
        out.accept(line.toString());
    }

    private void phase(String name) {
        if (!started) {
            return;
        }
        long now = clock.getAsLong();
        names.add(name);
        spans.add(now - mark);
        mark = now;
    }
}
