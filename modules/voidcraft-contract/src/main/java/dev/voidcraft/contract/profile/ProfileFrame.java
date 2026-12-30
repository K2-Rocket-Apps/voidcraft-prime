package dev.voidcraft.contract.profile;

import java.util.Optional;

/** One completed reporting interval. The elapsed server clock is relative to this server session. */
public record ProfileFrame(long sequence, long millis, TickSummary summary, Optional<WorkDetail> detail,
        boolean denied, long generation, long intervalMillis, int requestId, Interval interval) {
    public record Interval(int count, int meanUs, int peakUs, long peakTick, int late) {
        public Interval {
            if (count < 0 || meanUs < 0 || peakUs < meanUs || peakTick < 0 || late < 0 || late > count) {
                throw new IllegalArgumentException("invalid profiling interval");
            }
        }
    }

    public ProfileFrame forRequest(int id) {
        return new ProfileFrame(sequence, millis, summary, detail, denied, generation, intervalMillis, id, interval);
    }

    public ProfileFrame(long sequence, long millis, TickSummary summary, Optional<WorkDetail> detail,
            boolean denied, long generation, long intervalMillis) {
        this(sequence, millis, summary, detail, denied, generation, intervalMillis, 0,
                new Interval(0, 0, 0, 0, 0));
    }

    public ProfileFrame(long sequence, long millis, TickSummary summary, Optional<WorkDetail> detail,
            boolean denied) {
        this(sequence, millis, summary, detail, denied, 1, 1000);
    }

    public ProfileFrame {
        if (interval == null || generation <= 0 || intervalMillis <= 0 || sequence < 0 || millis < 0
                || summary == null || detail == null || denied && detail.isPresent()) {
            throw new IllegalArgumentException("invalid profiling frame");
        }
    }

    public static final ProfileFrame DENIED = new ProfileFrame(0, 0,
            new TickSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0), Optional.empty(), true);
}
