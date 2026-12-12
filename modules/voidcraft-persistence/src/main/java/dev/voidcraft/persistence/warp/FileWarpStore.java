package dev.voidcraft.persistence.warp;

import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code <world>/voidcraft/warp/warp.dat} (Issue #43, ADR-0171 D5). The navigation store's discipline, with one
 * addition the warp drive's journal needs: every save carries a generation, and {@link #acknowledged} says the newest
 * generation that is on disk, forced. The runtime enters a native move only once the save naming its intent is
 * acknowledged.
 *
 * <p><b>Load.</b> A missing file is a world where no ship has armed a warp yet. A file a newer build wrote is never
 * read and <b>never overwritten</b>: the store refuses to save for the run, so the newer build finds its file byte for
 * byte. A file that cannot be read at all is set aside as {@code warp.dat.unreadable}, beside it, and warp is held for
 * the run: a restart cannot recover moves it cannot read.
 *
 * <p><b>Save.</b> Bytes are encoded on the server thread from an immutable snapshot and written on one daemon thread,
 * latest wins: written whole to a temporary file, forced, and moved over the last, so a crash mid-save leaves the
 * previous file. {@link #close} writes whatever is pending before it returns.
 */
public final class FileWarpStore implements AutoCloseable {

    /** The file's name. */
    public static final String FILE = "warp.dat";

    /** What a load found. */
    public enum Outcome {
        /** No file: nothing saved yet. */
        ABSENT,
        /** Read. */
        LOADED,
        /** Written by a newer build: left as it is, and nothing is saved this run. */
        NEWER_SCHEMA_KEPT,
        /** Unreadable: set aside as {@code .unreadable}. */
        SET_ASIDE,
        /** Could not be read or set aside: left as it is, and nothing is saved this run. */
        KEPT_UNREAD
    }

    /**
     * A load's result.
     *
     * @param outcome what was found
     * @param saved what was read, present exactly when {@code outcome} is {@link Outcome#LOADED}
     * @param detail why, for the log
     */
    public record Load(Outcome outcome, Optional<WarpSaveCodec.Saved> saved, String detail) {
        public Load {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(saved, "saved");
            Objects.requireNonNull(detail, "detail");
        }
    }

    private final Path directory;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-warp-writer");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicReference<Pending> pending = new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicLong acknowledged = new java.util.concurrent.atomic.AtomicLong();

    private record Pending(byte[] bytes, long generation) { }
    private volatile boolean savesRefused;
    private volatile IOException lastFailure;

    /** @param directory {@code <world>/voidcraft/warp} */
    public FileWarpStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /**
     * @return what the file holds
     */
    public Load load() {
        Path file = directory.resolve(FILE);
        if (!Files.exists(file)) {
            return new Load(Outcome.ABSENT, Optional.empty(), "no warp.dat yet");
        }
        byte[] bytes;
        try {
            if (Files.size(file) > WarpSaveCodec.MAX_BYTES) {
                return setAside(file, "larger than " + WarpSaveCodec.MAX_BYTES + " bytes");
            }
            bytes = Files.readAllBytes(file);
        } catch (IOException unreadable) {
            savesRefused = true;
            return new Load(Outcome.KEPT_UNREAD, Optional.empty(),
                    "warp.dat could not be read (" + unreadable.getMessage() + "); it is left as it is and "
                            + "nothing is saved this run");
        }
        try {
            return new Load(Outcome.LOADED, Optional.of(WarpSaveCodec.decode(bytes)), "read");
        } catch (WarpSaveCodec.NewerSchemaException newer) {
            savesRefused = true;
            return new Load(Outcome.NEWER_SCHEMA_KEPT, Optional.empty(), newer.getMessage()
                    + "; it is left byte for byte and nothing is saved this run");
        } catch (RuntimeException corrupt) {
            return setAside(file, String.valueOf(corrupt.getMessage()));
        }
    }

    private Load setAside(Path file, String why) {
        try {
            FileReplace.move(file, directory.resolve(FILE + ".unreadable"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException cannot) {
            savesRefused = true;
            return new Load(Outcome.KEPT_UNREAD, Optional.empty(), "warp.dat is unreadable (" + why
                    + ") and could not be set aside (" + cannot.getMessage() + "); nothing is saved this run");
        }
        return new Load(Outcome.SET_ASIDE, Optional.empty(), "warp.dat was unreadable (" + why
                + "); it was set aside as warp.dat.unreadable");
    }

    /** @return whether this run may not save, because the file on disk is a newer build's */
    public boolean savesRefused() {
        return savesRefused;
    }

    /** @return the last write that failed since a write last succeeded, if any */
    public Optional<IOException> lastFailure() {
        return Optional.ofNullable(lastFailure);
    }

    /**
     * Queues a save; a later one replaces it if it has not been written yet, and acknowledging the later one
     * acknowledges every earlier generation with it.
     *
     * @param bytes the encoded file
     * @param generation this save's generation, larger than every earlier save's
     */
    public void save(byte[] bytes, long generation) {
        Objects.requireNonNull(bytes, "bytes");
        if (savesRefused) {
            return;
        }
        if (pending.getAndSet(new Pending(bytes, generation)) == null) {
            writer.execute(this::writePending);
        }
    }

    /** @return the newest save generation that is on disk, forced; zero before any */
    public long acknowledged() {
        return acknowledged.get();
    }

    private void writePending() {
        Pending next = pending.getAndSet(null);
        if (next == null) {
            return;
        }
        try {
            write(next.bytes());
            acknowledged.accumulateAndGet(next.generation(), Math::max);
            lastFailure = null;
        } catch (IOException failed) {
            lastFailure = failed;
        }
    }

    private final Object writeLock = new Object();

    private void write(byte[] bytes) throws IOException {
        // One writer at a time: a close that timed out waiting must not write the same temporary file beside it.
        synchronized (writeLock) {
            writeLocked(bytes);
        }
    }

    private void writeLocked(byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        Path temporary = directory.resolve(FILE + ".tmp");
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        FileReplace.move(temporary, directory.resolve(FILE), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    /** Writes whatever is pending, then stops the writer. */
    @Override
    public void close() {
        writer.shutdown();
        try {
            writer.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        writePending();
    }
}
