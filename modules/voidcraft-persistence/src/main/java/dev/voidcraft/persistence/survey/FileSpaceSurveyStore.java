package dev.voidcraft.persistence.survey;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code <world>/voidcraft/navigation/space-survey.dat} (plan 8.2 and 13.1, ADR-0184 D1), beside
 * {@code navigation.dat} and treated as it is.
 *
 * <p><b>Load.</b> A missing file is a world with no surveys yet. A file a newer build wrote is never read and
 * <b>never overwritten</b>: saves are refused for the run. A file that cannot be read is set aside as
 * {@code space-survey.dat.unreadable}.
 *
 * <p><b>Save.</b> Bytes are encoded on the server thread and written on one daemon thread, latest wins: a temporary
 * file is written whole, forced, and moved over the last through {@link FileReplace}, which retries the transient
 * refusals Windows gives while a scanner holds a file. No directory is opened to force it, which Windows refuses
 * (ADR-0170 A6). A refused or failed write leaves the previous file and is kept for the log, never thrown at the
 * server tick.
 */
public final class FileSpaceSurveyStore implements AutoCloseable {

    /** The file's name. */
    public static final String FILE = "space-survey.dat";

    /** What a load found. */
    public enum Outcome {
        /** No file yet. */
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
     * @param outcome what was found
     * @param saved what was read, the rows with her chart finds and surveys ahead; empty unless {@link Outcome#LOADED}
     * @param detail why, for the log
     */
    public record Load(Outcome outcome, SpaceSurveySaveCodec.Saved saved, String detail) {
        public Load {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(saved, "saved");
            Objects.requireNonNull(detail, "detail");
        }

        Load(Outcome outcome, List<SpaceSurveyLog.Row> rows, String detail) {
            this(outcome, new SpaceSurveySaveCodec.Saved(rows, List.of(), List.of()), detail);
        }

        /** @return the survey log's rows that were read */
        public List<SpaceSurveyLog.Row> rows() {
            return saved.rows();
        }
    }

    /** How the finished temporary file replaces the last; a test injects what Windows throws. */
    @FunctionalInterface
    public interface Replacement {
        /**
         * @param source the finished temporary file
         * @param target the file it replaces
         * @throws IOException when the replace is refused
         */
        void replace(Path source, Path target) throws IOException;
    }

    private final Path directory;
    private final Replacement replacement;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-survey-writer");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicReference<byte[]> pending = new AtomicReference<>();
    private final Object writeLock = new Object();
    private volatile boolean savesRefused;
    private volatile IOException lastFailure;

    /** @param directory {@code <world>/voidcraft/navigation} */
    public FileSpaceSurveyStore(Path directory) {
        this(directory, (source, target) -> FileReplace.move(source, target, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING));
    }

    /**
     * @param directory {@code <world>/voidcraft/navigation}
     * @param replacement how the temporary file replaces the last
     */
    public FileSpaceSurveyStore(Path directory, Replacement replacement) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.replacement = Objects.requireNonNull(replacement, "replacement");
    }

    /** @return what the file holds */
    public Load load() {
        Path file = directory.resolve(FILE);
        if (!Files.exists(file)) {
            return new Load(Outcome.ABSENT, List.of(), "no space-survey.dat yet");
        }
        byte[] bytes;
        try {
            if (Files.size(file) > SpaceSurveySaveCodec.MAX_BYTES) {
                return setAside(file, "larger than " + SpaceSurveySaveCodec.MAX_BYTES + " bytes");
            }
            bytes = Files.readAllBytes(file);
        } catch (IOException unreadable) {
            savesRefused = true;
            return new Load(Outcome.KEPT_UNREAD, List.of(), "space-survey.dat could not be read ("
                    + unreadable.getMessage() + "); it is left as it is and nothing is saved this run");
        }
        try {
            return new Load(Outcome.LOADED, SpaceSurveySaveCodec.decodeSaved(bytes), "read");
        } catch (SpaceSurveySaveCodec.NewerSchemaException newer) {
            savesRefused = true;
            return new Load(Outcome.NEWER_SCHEMA_KEPT, List.of(), newer.getMessage()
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
            return new Load(Outcome.KEPT_UNREAD, List.of(), "space-survey.dat is unreadable (" + why
                    + ") and could not be set aside (" + cannot.getMessage() + "); nothing is saved this run");
        }
        return new Load(Outcome.SET_ASIDE, List.of(), "space-survey.dat was unreadable (" + why
                + "); it was set aside as space-survey.dat.unreadable");
    }

    /** @return whether this run may not save, because the file on disk is a newer build's or unread */
    public boolean savesRefused() {
        return savesRefused;
    }

    /** @return the last write that failed since a write last succeeded, if any */
    public Optional<IOException> lastFailure() {
        return Optional.ofNullable(lastFailure);
    }

    /**
     * Queues a save on the writer thread; a later one replaces it if it has not been written yet.
     *
     * @param bytes the encoded file
     */
    public void save(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (savesRefused) {
            return;
        }
        if (pending.getAndSet(bytes) == null) {
            writer.execute(this::writePending);
        }
    }

    /**
     * Writes now, on the calling thread: for shutdown and tests.
     *
     * @param bytes the encoded file
     */
    public void saveNow(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (savesRefused) {
            return;
        }
        pending.set(null);
        writeRecording(bytes);
    }

    private void writePending() {
        byte[] bytes = pending.getAndSet(null);
        if (bytes != null) {
            writeRecording(bytes);
        }
    }

    private void writeRecording(byte[] bytes) {
        try {
            synchronized (writeLock) {
                write(bytes);
            }
            lastFailure = null;
        } catch (IOException failed) {
            lastFailure = failed;
        }
    }

    private void write(byte[] bytes) throws IOException {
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
        replacement.replace(temporary, directory.resolve(FILE));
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
