package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.contract.profile.TickSummary;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * One server lifetime. No subscription or measurements survive a restart.
 *
 * <p>A tick is measured from {@link #start} (Voidcraft's start-of-tick callback) to {@link #end}, or, when the ship
 * engine's adapter marks the server's whole tick, from {@link #open} to {@link #close}: that wider tick also holds
 * the engine's work before the first callback and after the last, and still not the pause between ticks. The
 * summary's tick times and the overview's wall use the same measure, so the two always agree.
 */
public final class ProfileSession {
    private final LongSupplier clock;
    private final TickHistory history = new TickHistory();
    private final ProfileWatch watch = new ProfileWatch();
    private final WorkLedger work;
    private boolean started, edged;
    private long opened;
    private long origin, last, sequence, intervalMillis;
    private long generation = 1;
    private long tick, peakTick, peak, sum;
    private int count, late;

    public ProfileSession(LongSupplier monotonic) {
        clock = monotonic;
        work = new WorkLedger(monotonic);
    }

    public WorkLedger work() {
        return work;
    }

    public TickSummary summary() {
        return history.summary();
    }

    public boolean watch(UUID id, ProfileRequest ask, boolean detail, boolean aggregate) {
        return watch.request(id, ask, detail, aggregate, clock.getAsLong());
    }

    public ProfileWatch.Decision subscribe(UUID id, ProfileRequest ask, boolean detail, boolean aggregate) {
        return watch.decide(id, ask, detail, aggregate, clock.getAsLong());
    }

    public void remove(UUID id) {
        watch.remove(id);
    }

    public void start() {
        if (edged) {
            // Voidcraft's start-of-tick work, inside a tick already opened.
            work.unassigned();
            return;
        }
        if (!started) {
            started = true;
            last = origin = clock.getAsLong();
        }
        work.begin(watch.detailed());
    }

    /**
     * The server's whole tick begins, before anything else in it: the tick is measured from here to {@link #close},
     * and until {@link #start} its time is Minecraft's (and the engine's, for what the engine marks).
     */
    public void open() {
        opened = clock.getAsLong();
        edged = true;
        if (!started) {
            started = true;
            last = origin = opened;
        }
        // The ledger's tick starts at the wall's own reading, so neither end can hold time the wall does not.
        work.open(watch.detailed(), opened);
    }

    /** @return whether the tick under way was opened by {@link #open}, so {@link #close} is what ends it */
    public boolean edged() {
        return edged;
    }

    /**
     * The server's whole tick ends, after everything else in it. The caller then gives {@link #end} this measure.
     *
     * @return nanoseconds since {@link #open}, or -1 when no tick was opened
     */
    public long close() {
        if (!edged) {
            return -1;
        }
        edged = false;
        long closed = clock.getAsLong();
        work.close(closed);
        return Math.max(0, closed - opened);
    }

    public void end(long nanos, long cpuNanos, long gcMillis, Predicate<UUID> operator, boolean aggregate,
            BiConsumer<UUID, ProfileFrame> send) {
        end(nanos, cpuNanos, gcMillis, operator, aggregate, ShipLabels.NONE, send);
    }

    /**
     * Closes one server tick and, once a second, publishes a frame to every subscriber.
     *
     * @param labels ship names, read only when a frame is published and only for ships it lists
     */
    public void end(long nanos, long cpuNanos, long gcMillis, Predicate<UUID> operator, boolean aggregate,
            ShipLabels labels, BiConsumer<UUID, ProfileFrame> send) {
        if (!started) {
            return;
        }
        work.finish(nanos, cpuNanos, gcMillis);
        long now = clock.getAsLong();
        history.add(now, nanos);
        tick++;
        count++;
        sum += nanos;
        if (nanos > 50_000_000) {
            late++;
        }
        if (nanos >= peak) {
            peak = nanos;
            peakTick = tick;
        }
        if (now - last < 1_000_000_000L) {
            return;
        }
        intervalMillis = (now - last) / 1_000_000;
        last = now;
        sequence++;
        try {
            publish(now, operator, aggregate, labels, send);
        } finally {
            sum = peak = peakTick = count = late = 0;
            if (work.ticks() != 0) {
                if (watch.detailed()) {
                    work.roll();
                } else {
                    work.reset();
                }
            }
        }
    }

    private void publish(long now, Predicate<UUID> operator, boolean aggregate, ShipLabels labels,
            BiConsumer<UUID, ProfileFrame> send) {
        var receivers = watch.players();
        if (receivers.isEmpty()) {
            return;
        }
        var summary = history.summary();
        var interval = new ProfileFrame.Interval(count, TickHistory.micros(sum / count),
                TickHistory.micros(peak), peakTick, late);
        var pages = new java.util.HashMap<ProfileRequest, ProfileFrame>();
        var names = new CachedLabels(labels);
        for (var id : receivers) {
            try {
                if (watch.expired(id, now)) {
                    watch.remove(id);
                    continue;
                }
                int requestId = watch.requestId(id);
                var ask = watch.allowed(id, operator.test(id), aggregate, now);
                ProfileFrame frame = ask.map(r -> r.forRequest(0)).map(request ->
                        pages.computeIfAbsent(request, key -> {
                    var page = key.detailed() && work.ticks() != 0
                            ? Optional.of(work.overview(key.focus(), key.focusId(), names))
                            : Optional.<TickOverview>empty();
                    return new ProfileFrame(sequence, (now - origin) / 1_000_000, summary, page, false,
                            generation, intervalMillis, 0, interval);
                })).orElse(ProfileFrame.DENIED);
                send.accept(id, frame.forRequest(requestId));
            } catch (RuntimeException unavailable) {
                // An unavailable connection or permission provider must not abort the server tick.
                remove(id);
            }
        }
    }

    /** One publication's labels: each ship's asked of the engine once, however many frames list her. */
    private static final class CachedLabels implements ShipLabels {
        private final ShipLabels source;
        private final java.util.Map<dev.voidcraft.model.ship.ShipHandle, String> slugs = new java.util.HashMap<>();
        private java.util.Collection<String> scenarios;

        CachedLabels(ShipLabels source) {
            this.source = source;
        }

        @Override
        public String slug(dev.voidcraft.model.ship.ShipHandle ship) {
            return slugs.computeIfAbsent(ship, source::slug);
        }

        @Override
        public java.util.Collection<String> scenarios() {
            if (scenarios == null) {
                scenarios = source.scenarios();
            }
            return scenarios;
        }
    }

    public void reset() {
        tick = sum = peak = peakTick = count = late = 0;
        generation++;
        started = edged = false;
        sequence = 0;
        work.reset();
        history.reset();
        watch.clear();
    }
}
