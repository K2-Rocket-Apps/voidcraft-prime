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

/** One server lifetime. No subscription or measurements survive a restart. */
public final class ProfileSession {
    private final LongSupplier clock;
    private final TickHistory history = new TickHistory();
    private final ProfileWatch watch = new ProfileWatch();
    private final WorkLedger work;
    private boolean started;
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
        if (!started) {
            started = true;
            last = origin = clock.getAsLong();
        }
        work.begin(watch.detailed());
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
        started = false;
        sequence = 0;
        work.reset();
        history.reset();
        watch.clear();
    }
}
