package dev.voidcraft.domain.collision;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/** Server-thread counters for collision work; snapshots allocate only when a caller asks for them. */
public final class CollisionStatistics {
    /** One minute at the nominal server tick rate. */
    public static final int WINDOW = 1_200;
    private final long[] reasons = new long[CollisionWitnessTracker.Reason.values().length];
    private final long[] events = new long[ContactEpisodeBook.EventKind.values().length];
    private final long[] tickNanos = new long[WINDOW];
    private final long[] serverTickNanos = new long[WINDOW];
    private long candidatePairs;
    private long sweeps;
    private long cellsSampled;
    private long patches;
    private long committedJoules;
    private boolean committedJoulesOverflow;
    private int next;
    private int filled;

    /** Count the actual work reported by one witness discovery. */
    public void report(CollisionWitnessTracker.Report report) {
        candidatePairs += report.candidatePairs();
        sweeps += report.sweptTests();
        cellsSampled += report.cellsRead();
        for (var entry : report.counts().entrySet()) {
            reasons[entry.getKey().ordinal()] += entry.getValue();
        }
        for (var result : report.results()) {
            if (result.witness().isPresent()) {
                patches++;
            }
        }
    }

    /** Count an episode event exactly where it is produced. */
    public void event(ContactEpisodeBook.Event event) {
        events[event.kind().ordinal()]++;
        if (event.kind() == ContactEpisodeBook.EventKind.COMMITTED) {
            if (event.joules() > Long.MAX_VALUE - committedJoules) {
                committedJoules = Long.MAX_VALUE;
                committedJoulesOverflow = true;
            } else {
                committedJoules += event.joules();
            }
        }
    }

    /** Close one server tick's measured collision work. */
    public void endTick(long nanos, long serverNanos) {
        tickNanos[next] = Math.max(0, nanos);
        serverTickNanos[next] = Math.max(0, serverNanos);
        next = (next + 1) % WINDOW;
        filled = Math.min(WINDOW, filled + 1);
    }

    /** Reset counters and the tick window. */
    public void reset() {
        Arrays.fill(reasons, 0);
        Arrays.fill(events, 0);
        Arrays.fill(tickNanos, 0);
        Arrays.fill(serverTickNanos, 0);
        candidatePairs = sweeps = cellsSampled = patches = committedJoules = 0;
        committedJoulesOverflow = false;
        next = filled = 0;
    }

    /** An immutable point-in-time copy for formatting outside the tick path. */
    public Snapshot snapshot() {
        Map<CollisionWitnessTracker.Reason, Long> reasonCounts = new EnumMap<>(CollisionWitnessTracker.Reason.class);
        for (var reason : CollisionWitnessTracker.Reason.values()) {
            reasonCounts.put(reason, reasons[reason.ordinal()]);
        }
        Map<ContactEpisodeBook.EventKind, Long> eventCounts = new EnumMap<>(ContactEpisodeBook.EventKind.class);
        for (var event : ContactEpisodeBook.EventKind.values()) {
            eventCounts.put(event, events[event.ordinal()]);
        }
        long[] samples = new long[filled];
        long[] serverSamples = new long[filled];
        for (int i = 0; i < filled; i++) {
            samples[i] = tickNanos[(next - filled + i + WINDOW) % WINDOW];
            serverSamples[i] = serverTickNanos[(next - filled + i + WINDOW) % WINDOW];
        }
        return new Snapshot(candidatePairs, sweeps, cellsSampled, patches, committedJoules, committedJoulesOverflow,
                reasonCounts, eventCounts, samples, serverSamples);
    }

    public record Snapshot(long candidatePairs, long sweeps, long cellsSampled, long patches, long committedJoules,
            boolean committedJoulesOverflow,
            Map<CollisionWitnessTracker.Reason, Long> reasons, Map<ContactEpisodeBook.EventKind, Long> events,
            long[] tickNanos, long[] serverTickNanos) {
        public Snapshot {
            reasons = Map.copyOf(reasons);
            events = Map.copyOf(events);
            tickNanos = tickNanos.clone();
            serverTickNanos = serverTickNanos.clone();
        }

        @Override public long[] tickNanos() { return tickNanos.clone(); }
        @Override public long[] serverTickNanos() { return serverTickNanos.clone(); }
    }
}
