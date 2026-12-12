package dev.voidcraft.persistence.io;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Objects;

/**
 * The one way Voidcraft's stores rename a finished staging file over the file it replaces.
 *
 * <p>On Windows a rename onto a file fails with {@link AccessDeniedException} (or a plain
 * {@link FileSystemException}, "being used by another process") while anything else holds either
 * file open without delete sharing: Defender scanning the file just written, the search indexer,
 * a backup or sync client. The hold lasts milliseconds, and a store that writes every tick or
 * every second meets it sooner or later; on 2026-12-12 it ended the owner's integrated server
 * through {@code FileReactorStore}. So on Windows such a refusal is retried a few times with a
 * short back-off (at most {@value #MAX_WAIT_MILLIS} ms in all, the way Minecraft's own
 * {@code Util.safeReplaceFile} retries) before it is thrown. Anywhere else the first failure is
 * thrown at once: on Linux a refused rename is a permission or file-system fault that waiting
 * does not change, and a retry would only stall the caller.
 *
 * <p>The options are passed to {@link Files#move} unchanged. Nothing here falls back from an
 * atomic move to a non-atomic one: a caller that does so catches
 * {@link java.nio.file.AtomicMoveNotSupportedException} itself, as before.
 */
public final class FileReplace {

    /** Sleeps before attempts 2 to 6; the first attempt does not wait. */
    private static final long[] BACKOFF_MILLIS = {1, 2, 4, 8, 16};

    /** The most a refused rename can wait in total before its failure is thrown. */
    public static final long MAX_WAIT_MILLIS = 31;

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");

    private static final FileReplace PLATFORM = new FileReplace(WINDOWS, Files::move, Thread::sleep);

    private final boolean retryTransientDenials;
    private final Mover mover;
    private final Sleeper sleeper;

    FileReplace(boolean retryTransientDenials, Mover mover, Sleeper sleeper) {
        this.retryTransientDenials = retryTransientDenials;
        this.mover = Objects.requireNonNull(mover, "mover");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /**
     * Atomically replaces {@code target} with {@code source}: {@code ATOMIC_MOVE} and
     * {@code REPLACE_EXISTING}, retried on Windows while another process briefly holds a file.
     *
     * @param source the finished, closed staging file
     * @param target the file it replaces
     * @throws IOException the last refusal, or any other failure at once
     */
    public static void atomically(Path source, Path target) throws IOException {
        PLATFORM.moveWith(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * {@link Files#move} with the given options, retried on Windows while another process briefly
     * holds a file.
     *
     * @param source the file to move
     * @param target where it goes
     * @param options passed to {@link Files#move} unchanged
     * @throws IOException the last refusal, or any other failure at once
     */
    public static void move(Path source, Path target, CopyOption... options) throws IOException {
        PLATFORM.moveWith(source, target, options);
    }

    /** @return whether this JVM runs on Windows, where transient denials are retried */
    public static boolean retriesOnThisPlatform() {
        return WINDOWS;
    }

    void moveWith(Path source, Path target, CopyOption... options) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        int attempt = 0;
        while (true) {
            try {
                mover.move(source, target, options);
                return;
            } catch (FileSystemException refused) {
                if (!retryTransientDenials || !transientOnWindows(refused) || attempt >= BACKOFF_MILLIS.length) {
                    throw refused;
                }
                try {
                    sleeper.sleep(BACKOFF_MILLIS[attempt]);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    refused.addSuppressed(interrupted);
                    throw refused;
                }
                attempt++;
            }
        }
    }

    /**
     * A sharing violation or access denial: Java reports the first as a plain
     * {@link FileSystemException} and the second as {@link AccessDeniedException}. Every other
     * subclass (no such file, already exists, not empty, atomic move unsupported) is a fact about
     * the files that waiting does not change.
     */
    static boolean transientOnWindows(FileSystemException refused) {
        return refused instanceof AccessDeniedException || refused.getClass() == FileSystemException.class;
    }

    @FunctionalInterface
    interface Mover {
        Path move(Path source, Path target, CopyOption... options) throws IOException;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
