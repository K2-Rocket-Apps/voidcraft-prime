package dev.voidcraft.persistence.match;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.ActorRow;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.ShipRow;
import dev.voidcraft.model.match.MatchResults.SideRow;
import dev.voidcraft.model.match.MatchResults.TickStats;
import dev.voidcraft.model.match.MatchResults.Timings;
import dev.voidcraft.model.match.MatchResults.Totals;
import dev.voidcraft.model.match.MatchResults.WeaponCount;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded asynchronous archive for immutable match result snapshots. */
public final class MatchRecordStore implements AutoCloseable {

    private static final int QUEUE_CAPACITY = 64;

    private final Path directory;
    private final int retentionCount;
    private final MatchRecordCodec codec = new MatchRecordCodec();
    private final ThreadPoolExecutor writer;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<UUID, Entry> index = new HashMap<>();
    private volatile List<String> history = List.of();
    private volatile String lastFailure;

    /**
     * @param directory archive directory (normally {@code <world>/voidcraft/matches})
     * @param retentionCount maximum number of valid records to retain; from 1 through 1,000
     */
    public MatchRecordStore(Path directory, int retentionCount) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        if (retentionCount < 1 || retentionCount > 1_000) {
            throw new IllegalArgumentException("retentionCount must be from 1 through 1,000");
        }
        this.retentionCount = retentionCount;
        writer = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY), runnable -> {
                    Thread thread = new Thread(runnable, "voidcraft-match-record-writer");
                    thread.setDaemon(true);
                    return thread;
                });
        writer.execute(this::loadIndex);
    }

    /**
     * Queues an immutable owned copy. Returns false when the bounded queue is full or the store is closing;
     * {@link #failure()} also reports that refusal.
     */
    public boolean enqueue(MatchResults snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (closed.get()) {
            recordFailure("match record writer is closed");
            return false;
        }
        MatchResults owned = copy(snapshot);
        try {
            writer.execute(() -> writeRecord(owned));
            return true;
        } catch (java.util.concurrent.RejectedExecutionException full) {
            recordFailure("match record writer queue is full");
            return false;
        }
    }

    /** Returns newest retained summaries first. The returned list is immutable and bounded by retention. */
    public List<String> history(int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("limit cannot be negative");
        }
        List<String> current = history;
        return List.copyOf(current.subList(0, Math.min(limit, current.size())));
    }

    /** Latest I/O, validation, or queue-capacity problem, if one has occurred. */
    public Optional<String> failure() {
        return Optional.ofNullable(lastFailure);
    }

    /** Waits until all currently queued store work is complete. Intended for shutdown and tests. */
    public void flush() {
        flush(30, TimeUnit.SECONDS);
    }

    /** A bounded barrier; package-visible so the stalled-writer contract can be tested without a 30 s sleep. */
    void flush(long timeout, TimeUnit unit) {
        if (timeout <= 0) {
            throw new IllegalArgumentException("flush budget must be positive");
        }
        if (writer.isShutdown()) {
            return;
        }
        FutureTask<Void> barrier = new FutureTask<>(() -> null);
        long budget = unit.toNanos(timeout);
        long started = System.nanoTime();
        try {
            if (!writer.getQueue().offer(barrier, budget, TimeUnit.NANOSECONDS)) {
                throw new java.util.concurrent.TimeoutException("queue did not drain");
            }
            barrier.get(Math.max(1, budget - (System.nanoTime() - started)), TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException timedOut) {
            barrier.cancel(false);
            writer.getQueue().remove(barrier);
            recordFailure("match record flush exceeded its time budget");
            throw new IllegalStateException("match record flush exceeded its time budget", timedOut);
        } catch (InterruptedException e) {
            barrier.cancel(false);
            writer.getQueue().remove(barrier);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while flushing match records", e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("match record flush failed", e.getCause());
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        RuntimeException flushFailure = null;
        try {
            flush();
        } catch (RuntimeException failure) {
            flushFailure = failure;
        }
        writer.shutdown();
        try {
            if (!writer.awaitTermination(30, TimeUnit.SECONDS)) {
                writer.shutdownNow();
                recordFailure("match record writer did not stop within 30 seconds");
            }
        } catch (InterruptedException e) {
            writer.shutdownNow();
            Thread.currentThread().interrupt();
            recordFailure("interrupted while closing match record writer");
        }
        if (flushFailure != null) {
            throw flushFailure;
        }
    }

    private void loadIndex() {
        try {
            Files.createDirectories(directory);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : files) {
                    if (Thread.currentThread().isInterrupted()) {
                        recordFailure("match archive scan interrupted");
                        return;
                    }
                    UUID id = idFromFilename(file.getFileName().toString());
                    if (id == null) {
                        continue;
                    }
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) {
                        recordFailure("preserved non-regular match record " + file.getFileName());
                        continue;
                    }
                    try {
                        long size = Files.size(file);
                        if (size < 1 || size > MatchRecordCodec.MAX_RECORD_BYTES) {
                            recordFailure("preserved match record outside size bound " + file.getFileName());
                            continue;
                        }
                        MatchResults result = codec.decode(Files.readAllBytes(file));
                        if (!id.equals(result.matchId())) {
                            recordFailure("preserved filename/content mismatch " + file.getFileName());
                            continue;
                        }
                        // Stream the whole directory, retaining at most the newest configured count plus
                        // this entry. A lowered retention setting must not skip an arbitrary file prefix.
                        synchronized (index) {
                            index.put(id, new Entry(result,
                                    Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS)));
                            trimRetention();
                        }
                    } catch (IOException | IllegalArgumentException problem) {
                        // Corrupt, unreadable, and unknown-schema records remain untouched for a compatible build.
                        recordFailure("preserved unreadable match record " + file.getFileName() + ": "
                                + message(problem));
                    }
                }
            }
            synchronized (index) {
                publishHistory();
            }
        } catch (IOException | RuntimeException failure) {
            recordFailure("failed to scan match archive: " + message(failure));
        }
    }

    private void writeRecord(MatchResults result) {
        UUID id = result.matchId();
        Path target = file(id);
        Path temporary = null;
        long modifiedMillis;
        try {
            byte[] encoded = codec.encode(result);
            Files.createDirectories(directory);
            modifiedMillis = nextModifiedMillis();
            ensureDirectChild(target);
            if (Files.isSymbolicLink(target)) {
                throw new IOException("refusing symbolic-link match record " + target.getFileName());
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("refusing non-regular match record " + target.getFileName());
                }
                long size = Files.size(target);
                if (size < 1 || size > MatchRecordCodec.MAX_RECORD_BYTES) {
                    throw new IOException("refusing to overwrite invalid existing record " + target.getFileName());
                }
                MatchResults previous = codec.decode(Files.readAllBytes(target));
                if (!id.equals(previous.matchId())) {
                    throw new IOException("refusing to overwrite a record with a different match ID");
                }
            }
            temporary = Files.createTempFile(directory, id + ".", ".tmp");
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer bytes = ByteBuffer.wrap(encoded);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            ensureDirectChild(temporary);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                // Same-directory replacement is the platform fallback; the prior record is not opened or truncated.
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.setLastModifiedTime(target, FileTime.fromMillis(modifiedMillis));
            } catch (IOException timestampFailure) {
                recordFailure("could not persist match ordering time for " + id + ": " + message(timestampFailure));
            }
            syncDirectory();
            synchronized (index) {
                index.put(id, new Entry(result, FileTime.fromMillis(modifiedMillis)));
                trimRetention();
                publishHistory();
            }
        } catch (IOException | RuntimeException failure) {
            recordFailure("failed to write match " + id + ": " + message(failure));
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // A leftover temp file is not a match record and is never included in history or retention.
                }
            }
        }
    }

    private void trimRetention() {
        List<Entry> newest = newestFirst();
        for (int i = retentionCount; i < newest.size(); i++) {
            Entry old = newest.get(i);
            UUID id = old.result().matchId();
            Path path = file(id);
            try {
                if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                MatchResults current = codec.decode(Files.readAllBytes(path));
                if (!current.matchId().equals(id)) {
                    continue;
                }
                Files.delete(path);
            } catch (IOException | IllegalArgumentException failure) {
                recordFailure("failed to prune match " + id + ": " + message(failure));
            } finally {
                // A failed disk prune stays diagnosed and will be retried on restart; it cannot grow
                // the in-memory index or displace the newest operator-visible history.
                index.remove(id);
            }
        }
    }

    private List<Entry> newestFirst() {
        return index.values().stream().sorted(Comparator.comparing(Entry::modified).reversed()
                .thenComparing(entry -> entry.result().matchId().toString())).toList();
    }

    private long nextModifiedMillis() {
        long greatest = index.values().stream().mapToLong(entry -> entry.modified().toMillis()).max().orElse(0L);
        return Math.max(System.currentTimeMillis(), greatest + 1L);
    }

    private void publishHistory() {
        history = newestFirst().stream().limit(retentionCount).map(MatchRecordStore::summary).toList();
    }

    private static String summary(Entry entry) {
        MatchResults result = entry.result();
        return result.matchId() + "  " + oneLine(result.outcome()) + " / " + oneLine(result.cause())
                + "  winner=" + result.winner()
                + "  ships=" + result.ships().size() + " actors=" + result.actors().size() + " ticks="
                + result.timings().setupTicks() + "/" + result.timings().liveTicks() + "/"
                + result.timings().resetTicks();
    }

    private static String oneLine(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            result.append(Character.isISOControl(character) ? ' ' : character);
        }
        return result.toString();
    }

    private void syncDirectory() {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | RuntimeException unsupported) {
            // Windows and some providers do not permit opening a directory channel.
        }
    }

    private void ensureDirectChild(Path file) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.getParent().equals(directory)) {
            throw new IOException("match record path escaped archive directory");
        }
    }

    private Path file(UUID id) {
        return directory.resolve(id + ".json");
    }

    private static UUID idFromFilename(String name) {
        if (!name.endsWith(".json")) {
            return null;
        }
        try {
            UUID id = UUID.fromString(name.substring(0, name.length() - 5));
            return (id + ".json").equals(name) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private void recordFailure(String problem) {
        lastFailure = problem;
    }

    private static String message(Throwable failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    private static MatchResults copy(MatchResults source) {
        List<ShipRow> ships = source.ships().stream().map(row -> new ShipRow(row.index(), row.name(), row.side(),
                row.status(), copy(row.totals()))).toList();
        List<ActorRow> actors = source.actors().stream().map(row -> new ActorRow(row.key(), row.player(), row.name(),
                row.ai(), row.ship(), row.side(), copy(row.totals()), Map.copyOf(row.roleTicks()))).toList();
        List<SideRow> sides = source.sides().stream().map(row -> new SideRow(row.side(), copy(row.totals()))).toList();
        List<Award> awards = source.awards().stream().map(row -> new Award(row.title(), row.actorIndex())).toList();
        Timings timings = new Timings(source.timings().setupTicks(), source.timings().liveTicks(),
                source.timings().resetTicks());
        TickStats ticks = new TickStats(source.ticks().samples(), source.ticks().p50Nanos(), source.ticks().p95Nanos(),
                source.ticks().p99Nanos(), source.ticks().maxNanos());
        return new MatchResults(source.matchId(), source.definition(), source.outcome(), source.cause(),
                source.winner(),
                List.copyOf(source.participants()), ships, actors, sides, awards, timings, ticks, source.health());
    }

    private static Totals copy(Totals totals) {
        return new Totals(totals.shieldDealt(), totals.hullDealt(), totals.shieldTaken(), totals.hullTaken(),
                totals.kills(), totals.assists(), totals.disables(), totals.destructions(), totals.repairs(),
                totals.aliveTicks(), totals.weapons().stream().map(weapon -> new WeaponCount(weapon.family(),
                        weapon.shots(), weapon.hits())).toList());
    }

    private record Entry(MatchResults result, FileTime modified) { }
}
