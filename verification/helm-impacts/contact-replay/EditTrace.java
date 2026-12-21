package dev.voidcraft.adapter.vs.contact;

/** Single-server-thread recording for an isolated full-ship flight. No world references. */
public final class EditTrace {
    public interface Sink {
        void accept(int index, int tick, long completion, long elapsed, long cpu);
    }

    private final int[] ticks;
    private final long[] times, durations, cpuTimes;
    private int count;

    public EditTrace(int surveyedCells) {
        ticks = new int[surveyedCells];
        times = new long[surveyedCells];
        durations = new long[surveyedCells];
        cpuTimes = new long[surveyedCells];
    }

    public int count() {
        return count;
    }

    public void record(int index, int tick, long start, long completion, long cpu) {
        if (index != count || index >= ticks.length || completion - start < 0 || cpu < 0
                || index > 0 && (tick < ticks[index - 1] || completion - times[index - 1] < 0))
            throw new IllegalArgumentException("invalid edit observation");
        ticks[index] = tick;
        times[index] = completion;
        durations[index] = completion - start;
        cpuTimes[index] = cpu;
        count++;
    }

    public void emit(Sink sink) {
        for (int i = 0; i < count; i++)
            sink.accept(i, ticks[i], times[i], durations[i], cpuTimes[i]);
    }
}
