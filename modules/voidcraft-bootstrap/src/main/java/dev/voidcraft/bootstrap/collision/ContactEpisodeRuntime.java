package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.CollisionInspector;
import dev.voidcraft.domain.collision.CollisionStatistics;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.collision.FileContactEpisodeStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The contact episode book for one server run (Issue #647, A4): opens {@code <world>/voidcraft/collision/}, reads
 * back and reconciles what the last run saved, feeds the book each tick from A2's tracker, and writes changed shards
 * at most once a second and at shutdown. Nothing here deals damage: with no damage consumer in this build every
 * pulse's work is released as {@code GATE_OFF}, and the commit probe answers that nothing committed.
 */
public final class ContactEpisodeRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/collision");
    /** Simulation ticks between shard writes. */
    public static final long WRITE_INTERVAL_TICKS = 20;

    private final FileContactEpisodeStore store;
    private final ContactEpisodeBook book;
    /** Issue #668 (C1): the slice journal and the one coordinator every collision commit goes through. */
    private final dev.voidcraft.persistence.collision.FileContactSliceJournal journal;
    private final dev.voidcraft.domain.collision.ContactSliceCoordinator coordinator;
    private List<dev.voidcraft.domain.collision.ContactSliceJournal.Entry> bootEntries = List.of();
    private final List<String> bootLines;
    private long lastWrite = Long.MIN_VALUE;
    private long bytesWritten;
    private long writeFailures;
    private long lastWriteNanos;
    private final CollisionStatistics statistics = new CollisionStatistics();
    /** Issue #651 (B4): the ground-crash driver's own lines for {@code collision stats}. */
    private volatile java.util.function.Supplier<List<String>> groundCrash =
            () -> List.of("ground crash #651: not running");
    private Consumer<ContactEpisodeBook.Event> eventObserver = event -> { };

    private ContactEpisodeRuntime(FileContactEpisodeStore store, ContactEpisodeBook book, List<String> bootLines,
            dev.voidcraft.persistence.collision.FileContactSliceJournal journal) {
        this.store = store;
        this.book = book;
        this.journal = journal;
        this.coordinator = new dev.voidcraft.domain.collision.ContactSliceCoordinator(book, journal, faultPause());
        this.bootLines = List.copyOf(bootLines);
        book.useEventObserver(event -> {
            statistics.event(event);
            eventObserver.accept(event);
        });
        book.useTransitionObserver(this::logTransition);
    }

    /**
     * Opens the book. A store that cannot be opened leaves collisions without a book this run, logged, rather than
     * reusing an earlier boot's identities.
     *
     * @param directory {@code <world>/voidcraft/collision}
     * @param swept ships a dead match left, which the crash sweep removes: their episodes end now
     * @param tick the simulation tick
     * @return the runtime, or empty when the store could not be opened
     */
    public static Optional<ContactEpisodeRuntime> open(Path directory, Collection<ShipKey> swept, long tick) {
        try {
            FileContactEpisodeStore store = FileContactEpisodeStore.open(directory);
            FileContactEpisodeStore.Loaded loaded = store.load();
            // Issue #668 (C1): what each journalled slice committed answers the book's probe, so a restart settles
            // it from that and never commits it again (ADR-0169 D9). A journal that cannot be opened turns
            // collisions off this run, as an unreadable generation does, rather than risk a second commit.
            var journal = dev.voidcraft.persistence.collision.FileContactSliceJournal.open(directory.resolve("slices"));
            var slices = journal.load();
            ContactEpisodeBook book = new ContactEpisodeBook(store.generation(), loaded.fenced());
            var records = dev.voidcraft.domain.collision.ContactSliceJournal.recover(loaded.episodes(),
                    slices.entries());
            book.rehydrate(records, dev.voidcraft.domain.collision.ContactSliceJournal.probe(
                    slices.entries(), slices.unreadableEpisodes()), tick);
            for (var record : records) {
                if (slices.unreadableEpisodes().stream().anyMatch(lost ->
                        lost[0] == record.id().generation() && lost[1] == record.id().ordinal())) {
                    book.refusePending(record.id());
                }
            }
            for (ShipKey ship : swept) {
                book.forget(ship, tick);
            }
            List<String> lines = new ArrayList<>(loaded.lines());
            lines.addAll(slices.lines());
            lines.add(0, "contact episodes: generation " + store.generation() + ", " + book.snapshot().open().size()
                    + " open after reconciliation, " + loaded.fenced().size() + " fenced ship(s)");
            ContactEpisodeRuntime runtime = new ContactEpisodeRuntime(store, book, lines, journal);
            for (String line : lines) {
                LOGGER.info("Voidcraft {}", line);
            }
            runtime.bootEntries = List.copyOf(slices.entries());
            runtime.writeAll(tick);
            return Optional.of(runtime);
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("Voidcraft contact episodes are off this run: {}", failed.toString());
            return Optional.empty();
        }
    }

    /** @return the book */
    public ContactEpisodeBook book() {
        return book;
    }

    /** @param tracker A2's tracker, told which ships' poses to report next */
    public void watch(CollisionWitnessTracker tracker) {
        tracker.watch(book.watched());
    }

    /**
     * P3, after the tracker's {@code discover}.
     *
     * @param report the tracker's report
     * @param tick the simulation tick
     * @param config the collision configuration
     * @param resident whether a ship is active
     */
    public void observe(CollisionWitnessTracker.Report report, long tick, CollisionConfig config,
            Predicate<ShipKey> resident) {
        statistics.report(report);
        book.observe(report, tick, config, resident);
    }

    private void logTransition(ContactEpisodeBook.TransitionNotice notice) {
        var transition = notice.transition();
        if (Boolean.getBoolean("voidcraft.bridgeDiagnostics")) {
            LOGGER.info("collision {} t{} {} -> {} reason={} sequence={}", notice.episode(), transition.tick(),
                    transition.from(), transition.to(), transition.reason(), transition.sequence());
        } else if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("collision {} t{} {} -> {} reason={} sequence={}", notice.episode(), transition.tick(),
                    transition.from(), transition.to(), transition.reason(), transition.sequence());
        }
    }

    /** Attach the Bug Recorder's server-thread observer. */
    public void useEventObserver(Consumer<ContactEpisodeBook.Event> observer) {
        eventObserver = java.util.Objects.requireNonNull(observer, "observer");
    }

    private dev.voidcraft.domain.collision.CollisionMaterialPort terrainMaterial;

    /** Issue #650 (B3): where the inspector reads a ground contact's world cell. */
    public void useTerrainMaterial(dev.voidcraft.domain.collision.CollisionMaterialPort port) {
        terrainMaterial = java.util.Objects.requireNonNull(port, "port");
    }

    /** Read the bounded inspector without rerunning a solve. */
    public List<String> inspect(ShipKey ship, Optional<String> episode, CollisionConfig config) {
        var port = terrainMaterial;
        return CollisionInspector.inspect(book, ship, episode, System.nanoTime(), config, witness -> {
            if (port == null
                    || !(witness.bodyB() instanceof dev.voidcraft.model.collision.CollisionWitness.Terrain t)) {
                return Optional.empty();
            }
            return port.terrainMaterial(witness.dimension(), t.cell()).value();
        });
    }

    /** End one sample of collision work. */
    public void recordTick(long nanos, long serverNanos) {
        statistics.endTick(nanos, serverNanos);
    }

    /** Read or clear counters, with pending work derived from the current authoritative book. */
    /**
     * Issue #651 (B4): what {@code collision stats} prints for the ground-crash driver.
     *
     * @param lines its counters and recent outcomes
     */
    public void useGroundCrash(java.util.function.Supplier<List<String>> lines) {
        groundCrash = java.util.Objects.requireNonNull(lines, "lines");
    }

    public List<String> stats(boolean reset) {
        if (reset) {
            statistics.reset();
        }
        var counts = statistics.snapshot();
        var events = counts.events();
        long pending = 0;
        long reserved = 0;
        boolean pendingSaturated = false;
        boolean reservedSaturated = false;
        for (EpisodeRecord episode : book.snapshot().open()) {
            long nextPending = episode.ledger().pending();
            long nextReserved = episode.ledger().reserved();
            if (nextPending > Long.MAX_VALUE - pending) {
                pending = Long.MAX_VALUE;
                pendingSaturated = true;
            } else {
                pending += nextPending;
            }
            if (nextReserved > Long.MAX_VALUE - reserved) {
                reserved = Long.MAX_VALUE;
                reservedSaturated = true;
            } else {
                reserved += nextReserved;
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("collision stats since reset: candidate-pairs=" + counts.candidatePairs() + " sweeps="
                + counts.sweeps() + " patches=" + counts.patches() + " cells-sampled=" + counts.cellsSampled()
                + " cells-mutated=see ground crash #651");
        lines.add("episodes: started=" + events.get(ContactEpisodeBook.EventKind.OPENED) + " closed="
                + events.get(ContactEpisodeBook.EventKind.CLOSED) + " cancelled="
                + events.get(ContactEpisodeBook.EventKind.CANCELLED) + " duplicates="
                + (events.get(ContactEpisodeBook.EventKind.DUPLICATE_FACT)
                        + events.get(ContactEpisodeBook.EventKind.DUPLICATE_ACK)) + " deferrals="
                + events.get(ContactEpisodeBook.EventKind.DEFERRED));
        lines.add("joules: consumed-since-reset=" + counts.committedJoules()
                + (counts.committedJoulesOverflow() ? "+ (saturated)" : "") + " pending=" + pending
                + (pendingSaturated ? "+ (saturated)" : "") + " reserved=" + reserved
                + (reservedSaturated ? "+ (saturated)" : "") + " ledger-mismatches="
                + events.get(ContactEpisodeBook.EventKind.LEDGER_MISMATCH));
        lines.addAll(groundCrash.get());
        lines.add(coordinator.describe() + " journalBytes=" + journal.bytesWritten() + " journalFiles="
                + journal.writes() + " dir=" + journal.directory());
        lines.add("witness reasons #645: " + counts.reasons());
        lines.add("episode events #647: " + events);
        long[] ticks = counts.tickNanos();
        if (ticks.length == 0) {
            lines.add("collision tick: no samples");
        } else {
            long sum = 0;
            long measuredCollision = 0;
            long measuredServer = 0;
            long[] serverTicks = counts.serverTickNanos();
            for (int i = 0; i < ticks.length; i++) {
                sum += ticks[i];
                if (serverTicks[i] > 0) {
                    measuredCollision += ticks[i];
                    measuredServer += serverTicks[i];
                }
            }
            java.util.Arrays.sort(ticks);
            lines.add(String.format(Locale.ROOT, "collision tick: window=%d mean=%.4f p95=%.4f max=%.4f ms",
                    ticks.length, sum / (double) ticks.length / 1e6,
                    ticks[(int) Math.ceil(ticks.length * 0.95) - 1] / 1e6, ticks[ticks.length - 1] / 1e6));
            lines.add(measuredServer == 0 ? "server tick share: unavailable"
                    : String.format(Locale.ROOT, "server tick share: %.4f%% (measured ticks only)",
                            100.0 * measuredCollision / measuredServer));
        }
        return List.copyOf(lines);
    }

    /**
     * P10: write changed shards, at most once every {@link #WRITE_INTERVAL_TICKS}.
     *
     * @param tick the simulation tick
     */
    public void persist(long tick) {
        if (lastWrite != Long.MIN_VALUE && tick - lastWrite < WRITE_INTERVAL_TICKS && tick >= lastWrite) {
            return;
        }
        writeAll(tick);
    }

    /**
     * Write every changed shard now (shutdown).
     *
     * @param tick the simulation tick
     */
    public void writeAll(long tick) {
        lastWrite = tick;
        long started = System.nanoTime();
        boolean anyFailed = false;
        for (ContactEpisodeBook.ShardWrite write : book.drainDirty()) {
            try {
                journal.beforeShard(write, bootEntries);
                journal.beforeShard(write, coordinator.held());
                bytesWritten += store.write(write);
                book.written(write);
            } catch (IOException | RuntimeException failed) {
                writeFailures++;
                anyFailed = true;
                book.writeFailed(write);
                LOGGER.error("Voidcraft contact episodes of {} could not be saved; tried again next write: {}",
                        write.ship(), failed.toString());
            }
        }
        lastWriteNanos = System.nanoTime() - started;
        if (!anyFailed) {
            // The book's saved ledger now holds every boot-time settlement: the journal need not answer them again.
            var failed = new java.util.ArrayList<dev.voidcraft.domain.collision.ContactSliceJournal.Entry>();
            for (var entry : bootEntries) {
                var key = entry.key();
                try {
                    journal.remove(key);
                } catch (IOException | RuntimeException removeFailed) {
                    failed.add(entry);
                    LOGGER.warn("Voidcraft collision slice {} journal not removed: {}", key.text(),
                            removeFailed.toString());
                }
            }
            bootEntries = List.copyOf(failed);
            // A journal now contains enough geometry to resume a front even without a shard.
            // Retire closed intents once the retirement itself has reached disk.
            coordinator.prune(tick, 0);
        }
    }

    /** @return the coordinator every collision slice commits through (Issue #668) */
    public dev.voidcraft.domain.collision.ContactSliceCoordinator coordinator() {
        return coordinator;
    }

    /**
     * {@code -Dvoidcraft.collision.faultPause=<after-reserve|between-commits|before-acknowledge|before-publish>},
     * honoured only with the developer flag: the server thread blocks at that point of the first slice to reach it,
     * so a harness can {@code kill -KILL} it exactly there (the transporter's and the planet transfer's pattern).
     */
    private static dev.voidcraft.domain.collision.ContactSliceCoordinator.Faults faultPause() {
        if (!Boolean.getBoolean("voidcraft.devCommands")) {
            return dev.voidcraft.domain.collision.ContactSliceCoordinator.Faults.NONE;
        }
        var point = dev.voidcraft.domain.collision.ContactSliceCoordinator.FaultPoint.parse(
                System.getProperty("voidcraft.collision.faultPause"));
        if (point.isEmpty()) {
            return dev.voidcraft.domain.collision.ContactSliceCoordinator.Faults.NONE;
        }
        LOGGER.warn("Voidcraft collision fault pause armed at {}", point.get().spelling());
        return (reached, slice) -> {
            if (reached != point.get()) {
                return;
            }
            LOGGER.warn("Voidcraft collision fault pause reached {} slice={}", reached.spelling(), slice.causeRef());
            while (true) {
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        };
    }

    /**
     * {@code /voidcraftdev collision episodes}: the book as the server holds it. Developer-only, permission 4.
     *
     * @return the lines
     */
    public List<String> describe() {
        ContactEpisodeBook.Snapshot snapshot = book.snapshot();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "contact episodes: generation %d, tick %d, %d open (%d holding work), %d recent; observe %.3f ms"
                        + " (max %.3f); %d bytes written, %d failed writes, last write %.3f ms; dir %s",
                snapshot.generation(), snapshot.tick(), snapshot.open().size(), snapshot.unsettledEpisodes(),
                snapshot.recent().size(), snapshot.lastObserveNanos() / 1e6, snapshot.maxObserveNanos() / 1e6,
                bytesWritten, writeFailures, lastWriteNanos / 1e6, store.directory()));
        if (!snapshot.fenced().isEmpty()) {
            lines.add("fenced (newer-schema shard): " + snapshot.fenced());
        }
        StringBuilder counts = new StringBuilder("counts:");
        for (Map.Entry<ContactEpisodeBook.EventKind, Long> entry : new java.util.TreeMap<>(snapshot.counts())
                .entrySet()) {
            counts.append(' ').append(entry.getKey().name().toLowerCase(Locale.ROOT)).append('=')
                    .append(entry.getValue());
        }
        lines.add(counts.toString());
        for (EpisodeRecord episode : snapshot.open()) {
            lines.add("open " + line(episode));
        }
        for (EpisodeRecord episode : snapshot.recent()) {
            lines.add("ended " + line(episode));
        }
        for (String boot : bootLines) {
            lines.add("boot: " + boot);
        }
        return lines;
    }

    /** @return the last events of the trace, one line each */
    public List<String> trace() {
        List<String> lines = new ArrayList<>();
        for (ContactEpisodeBook.Event event : book.snapshot().events()) {
            lines.add(String.format(Locale.ROOT, "t%d %s %s %d J %s", event.tick(),
                    event.kind().name().toLowerCase(Locale.ROOT),
                    event.episode().map(Object::toString).orElse("-"), event.joules(), event.detail()));
        }
        return lines;
    }

    /**
     * One episode on one line. No cell, block or component of either hull is printed: an anchor is reduced to its
     * ship and the counts, so the line reveals no hidden construction.
     */
    static String line(EpisodeRecord episode) {
        WorkLedger ledger = episode.ledger();
        StringBuilder released = new StringBuilder();
        for (Map.Entry<WorkLedger.ReleaseReason, Long> entry : ledger.released().entrySet()) {
            released.append(released.length() == 0 ? "" : ",").append(entry.getKey().name().toLowerCase(Locale.ROOT))
                    .append('=').append(entry.getValue());
        }
        return String.format(Locale.ROOT,
                "%s %s %s vs %s state=%s first=%d last=%d pulses=%d continuing=%d patches=%d separated=%b"
                        + " J generated=%d pending=%d reserved=%d consumed=%d released{%s} slices=%d seq=%d",
                episode.id().text(), episode.id().dimension().path(), episode.a(),
                episode.b().map(Object::toString).orElse("terrain"), episode.state(), episode.first().callback(),
                episode.last().callback(), episode.pulses(), episode.continuing(), episode.patches().size(),
                episode.separated(), ledger.generated(), ledger.pending(), ledger.reserved(), ledger.consumed(),
                released, episode.slices().size(), episode.sequence());
    }
}
