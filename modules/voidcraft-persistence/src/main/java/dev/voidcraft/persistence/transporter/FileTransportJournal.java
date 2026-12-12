package dev.voidcraft.persistence.transporter;

import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportRecovery;
import dev.voidcraft.model.transporter.TransportJournalCodec;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The transport journal on disk (ADR-0153, plan section 19.3): {@code <dir>/<epoch>-<segment>.log}, append-only frames
 * of {@link TransportJournalCodec}, owned by one daemon writer thread.
 *
 * <p><b>The server thread never waits on a disk.</b> {@link #append} offers an immutable record to a bounded queue; the
 * writer appends it, forces the channel for an {@code Intent}, and only then marks that operation
 * {@linkplain #durable durable}. An intent the queue cannot take is never acknowledged, so its operation aborts with
 * {@code JOURNAL_NOT_DURABLE} rather than commit without a record.
 *
 * <p><b>Opening</b> reads every segment, appends a settlement for each unsettled intent ({@link TransportRecovery}: it
 * never moves anyone), renames an unreadable segment {@code .unreadable} and leaves it alone, and deletes every
 * segment whose intents are all settled. Each boot takes the next epoch, persisted in {@code epoch}, so no operation id
 * from an earlier run can be replayed.
 */
public final class FileTransportJournal implements TransportJournalPort, AutoCloseable {

    /** The queue's capacity: far above what a tick of every transporter could write. */
    public static final int QUEUE_CAPACITY = 4_096;

    /** The largest segment before the writer starts the next one. */
    public static final long SEGMENT_BYTES = 1L << 20;

    private static final Pattern SEGMENT = Pattern.compile("(\\d+)-(\\d+)\\.log");
    private static final Object STOP = new Object();

    private final Path directory;
    private final long epoch;
    private final BlockingQueue<Object> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final Set<TransportOperationId> durable = ConcurrentHashMap.newKeySet();
    private final Thread writer;
    private final List<String> recoveryLines;
    private volatile boolean failed;
    private volatile String failure = "";
    private final java.util.concurrent.atomic.AtomicLong dropped = new java.util.concurrent.atomic.AtomicLong();
    private int segment;
    private FileChannel channel;
    private long written;

    private FileTransportJournal(Path directory, long epoch, List<String> recoveryLines) {
        this.directory = directory;
        this.epoch = epoch;
        this.recoveryLines = List.copyOf(recoveryLines);
        this.writer = new Thread(this::run, "voidcraft-transport-journal");
        this.writer.setDaemon(true);
    }

    /**
     * Opens the journal: recovers what the previous run left, takes this boot's epoch and starts the writer.
     *
     * @param directory the journal's directory, created if absent
     * @param tick the tick to stamp recovery settlements with
     * @return the open journal
     * @throws IOException when the directory or the epoch file cannot be written
     */
    public static FileTransportJournal open(Path directory, long tick) throws IOException {
        Objects.requireNonNull(directory, "directory");
        Files.createDirectories(directory);
        List<String> lines = new ArrayList<>();
        long epoch = nextEpoch(directory);
        List<Path> read = new ArrayList<>();
        // Every readable segment first, then one settlement over all of them: an intent's Committed or Settled record
        // may be in the next segment, after a rollover.
        List<TransportJournalEntry> all = new ArrayList<>();
        for (Path file : segments(directory)) {
            List<TransportJournalEntry> entries;
            try {
                entries = TransportJournalCodec.decode(Files.readAllBytes(file));
            } catch (TransportJournalCodec.CorruptJournalException | IOException unreadable) {
                Path aside = file.resolveSibling(file.getFileName() + ".unreadable");
                FileReplace.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
                lines.add("set aside unreadable journal segment " + file.getFileName() + ": " + unreadable);
                continue;
            }
            all.addAll(entries);
            read.add(file);
        }
        List<TransportJournalEntry.Settled> recovered = TransportRecovery.settle(all, tick);
        for (TransportJournalEntry.Settled settled : recovered) {
            lines.add("settled " + settled.operation() + " as " + settled.outcome() + " on boot; nobody was moved");
        }
        FileTransportJournal journal = new FileTransportJournal(directory, epoch, lines);
        journal.segment = 0;
        journal.openSegment();
        for (TransportJournalEntry.Settled settled : recovered) {
            // The recovery's own settlements are written synchronously before the server runs, so the audit trail of
            // what a boot settled survives the segments it settled.
            journal.write(settled, false);
        }
        journal.channel.force(true);
        // Only now that the settlements are on storage may the segments they settle go.
        for (Path file : read) {
            Files.deleteIfExists(file);
        }
        journal.writer.start();
        return journal;
    }

    /**
     * @return why the writer stopped writing, empty while it works; after a failure no transport commits this run
     */
    public String failure() {
        return failure;
    }

    /** @return how many records a full queue refused; a refused intent is never acknowledged */
    public long droppedRecords() {
        return dropped.get();
    }

    /** @return what opening the journal found and did, one line each, for the log and the inspector */
    public List<String> recoveryLines() {
        return recoveryLines;
    }

    @Override
    public void append(TransportJournalEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (!queue.offer(entry)) {
            dropped.incrementAndGet();
        }
    }

    @Override
    public boolean durable(TransportOperationId operation) {
        return !failed && durable.contains(Objects.requireNonNull(operation, "operation"));
    }

    @Override
    public long serverEpoch() {
        return epoch;
    }

    /**
     * Stops the writer after it has written everything queued.
     */
    @Override
    public void close() {
        try {
            queue.put(STOP);
            writer.join(TimeUnit.SECONDS.toMillis(10));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void run() {
        try {
            while (true) {
                Object next = queue.take();
                if (next == STOP) {
                    break;
                }
                TransportJournalEntry entry = (TransportJournalEntry) next;
                try {
                    boolean force = entry instanceof TransportJournalEntry.Intent;
                    write(entry, force);
                    if (entry instanceof TransportJournalEntry.Intent intent) {
                        durable.add(intent.operation());
                    } else if (entry instanceof TransportJournalEntry.Settled settled) {
                        durable.remove(settled.operation());
                    }
                } catch (IOException writeFailure) {
                    failure = writeFailure.toString();
                    failed = true;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                if (channel != null) {
                    channel.force(true);
                    channel.close();
                }
            } catch (IOException ignored) {
                // Closing at shutdown: what is not forced is what a crash would have lost anyway.
            }
        }
    }

    private void write(TransportJournalEntry entry, boolean force) throws IOException {
        byte[] frame = TransportJournalCodec.encode(entry);
        if (written + frame.length > SEGMENT_BYTES) {
            channel.force(true);
            channel.close();
            segment++;
            openSegment();
        }
        ByteBuffer buffer = ByteBuffer.wrap(frame);
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
        written += frame.length;
        if (force) {
            channel.force(true);
        }
    }

    private void openSegment() throws IOException {
        Path file = directory.resolve(epoch + "-" + segment + ".log");
        channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        written = channel.size();
    }

    private static long nextEpoch(Path directory) throws IOException {
        Path file = directory.resolve("epoch");
        long last = 0;
        if (Files.exists(file)) {
            try {
                last = Long.parseLong(Files.readString(file, StandardCharsets.US_ASCII).trim());
            } catch (NumberFormatException unreadable) {
                // A torn epoch file: the segments still name the epochs they were written in.
                for (Path segment : segments(directory)) {
                    Matcher matcher = SEGMENT.matcher(segment.getFileName().toString());
                    if (matcher.matches()) {
                        last = Math.max(last, Long.parseLong(matcher.group(1)));
                    }
                }
            }
        }
        long next = last + 1;
        Path temporary = directory.resolve("epoch.tmp");
        Files.writeString(temporary, Long.toString(next), StandardCharsets.US_ASCII);
        try (FileChannel sync = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
            sync.force(true);
        }
        try {
            FileReplace.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            FileReplace.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return next;
    }

    private static List<Path> segments(Path directory) throws IOException {
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.log")) {
            for (Path file : files) {
                if (SEGMENT.matcher(file.getFileName().toString()).matches()) {
                    found.add(file);
                }
            }
        }
        found.sort((a, b) -> {
            Matcher x = SEGMENT.matcher(a.getFileName().toString());
            Matcher y = SEGMENT.matcher(b.getFileName().toString());
            x.matches();
            y.matches();
            int byEpoch = Long.compare(Long.parseLong(x.group(1)), Long.parseLong(y.group(1)));
            return byEpoch != 0 ? byEpoch : Long.compare(Long.parseLong(x.group(2)), Long.parseLong(y.group(2)));
        });
        return found;
    }
}
