package dev.voidcraft.contract.profile;

import java.util.Optional;

/** One completed reporting interval. The elapsed server clock is relative to this server session. */
public record ProfileFrame(long sequence, long millis, TickSummary summary, Optional<TickOverview> overview,
        boolean denied, long generation, long intervalMillis, int requestId, Interval interval) {
    public record Interval(int count, int meanUs, int peakUs, long peakTick, int late) {
        public static final Interval EMPTY = new Interval(0, 0, 0, 0, 0);

        public Interval {
            if (count < 0 || meanUs < 0 || peakUs < meanUs || peakTick < 0 || late < 0 || late > count) {
                throw new IllegalArgumentException("invalid profiling interval");
            }
        }
    }

    public ProfileFrame {
        if (interval == null || generation <= 0 || intervalMillis <= 0 || sequence < 0 || millis < 0
                || summary == null || overview == null || denied && overview.isPresent()) {
            throw new IllegalArgumentException("invalid profiling frame");
        }
    }

    public ProfileFrame(long sequence, long millis, TickSummary summary, Optional<TickOverview> overview,
            boolean denied) {
        this(sequence, millis, summary, overview, denied, 1, 1000, 0, Interval.EMPTY);
    }

    public static final ProfileFrame DENIED = new ProfileFrame(0, 0,
            new TickSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), Optional.empty(), true);

    public ProfileFrame forRequest(int id) {
        return new ProfileFrame(sequence, millis, summary, overview, denied, generation, intervalMillis, id, interval);
    }
}
