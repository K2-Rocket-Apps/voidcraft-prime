package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.CollisionWitnessTracker;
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
    private final List<String> bootLines;
    private long lastWrite = Long.MIN_VALUE;
    private long bytesWritten;
    private long writeFailures;
    private long lastWriteNanos;
    private long loggedEvents;
    private final java.util.Set<dev.voidcraft.model.collision.EpisodeId> loggedEnded = new java.util.HashSet<>();

    private ContactEpisodeRuntime(FileContactEpisodeStore store, ContactEpisodeBook book, List<String> bootLines) {
        this.store = store;
        this.book = book;
        this.bootLines = List.copyOf(bootLines);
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
            ContactEpisodeBook book = new ContactEpisodeBook(store.generation(), loaded.fenced());
            book.rehydrate(loaded.episodes(), ContactEpisodeBook.CommitProbe.NOTHING_COMMITS, tick);
            for (ShipKey ship : swept) {
                book.forget(ship, tick);
            }
            List<String> lines = new ArrayList<>(loaded.lines());
            lines.add(0, "contact episodes: generation " + store.generation() + ", " + book.snapshot().open().size()
                    + " open after reconciliation, " + loaded.fenced().size() + " fenced ship(s)");
            ContactEpisodeRuntime runtime = new ContactEpisodeRuntime(store, book, lines);
            for (String line : lines) {
                LOGGER.info("Voidcraft {}", line);
            }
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
        book.observe(report, tick, config, resident);
        log();
    }

    private void log() {
        ContactEpisodeBook.Snapshot snapshot = book.snapshot();
        long total = 0;
        for (long count : snapshot.counts().values()) {
            total += count;
        }
        long fresh = Math.min(total - loggedEvents, snapshot.events().size());
        loggedEvents = total;
        boolean info = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
        if (fresh <= 0 || !info && !LOGGER.isDebugEnabled()) {
            return;
        }
        List<ContactEpisodeBook.Event> events = snapshot.events();
        for (ContactEpisodeBook.Event event : events.subList(events.size() - (int) fresh, events.size())) {
            String text = String.format(Locale.ROOT, "contact episode t%d %s %s %d J %s", event.tick(),
                    event.kind().name().toLowerCase(Locale.ROOT), event.episode().map(Object::toString).orElse("-"),
                    event.joules(), event.detail());
            if (info) {
                LOGGER.info("Voidcraft {}", text);
            } else {
                LOGGER.debug("Voidcraft {}", text);
            }
        }
        if (info) {
            for (EpisodeRecord episode : snapshot.recent()) {
                if (loggedEnded.add(episode.id())) {
                    LOGGER.info("Voidcraft contact episode ended {}", line(episode));
                }
            }
        }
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
        for (ContactEpisodeBook.ShardWrite write : book.drainDirty()) {
            try {
                bytesWritten += store.write(write);
                book.written(write);
            } catch (IOException | RuntimeException failed) {
                writeFailures++;
                book.writeFailed(write);
                LOGGER.error("Voidcraft contact episodes of {} could not be saved; tried again next write: {}",
                        write.ship(), failed.toString());
            }
        }
        lastWriteNanos = System.nanoTime() - started;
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
