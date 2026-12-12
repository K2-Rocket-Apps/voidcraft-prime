package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * One directory of {@code ship-<key>.dat} reactor files. Saves write a uniquely named sibling
 * staging file, force and close it, and atomically move it onto the target. Load never deletes a
 * file it cannot parse.
 *
 * <p>The staging file is unique per write, as {@code FileShieldStore}'s is: on Windows a fixed
 * {@code ship-<key>.dat.tmp} written every tick can still be held open by a scanner or indexer
 * from the previous write, and the replace then fails with {@code AccessDeniedException}. Such a
 * failure leaves the last good file in place and is reported as an {@link UncheckedIOException};
 * {@link ReactorPersister} keeps the state dirty and tries again later rather than letting it end
 * the server tick.
 */
public final class FileReactorStore implements ReactorStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";
    private static final Object[] FILE_LOCKS = fileLocks();

    private final Path directory;
    private final ReactorFrameCodec codec;
    private final AtomicReplacement replacement;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FileReactorStore(Path directory, ReactorFrameCodec codec) {
        this(directory, codec, (source, target) -> FileReplace.move(
                source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    FileReactorStore(Path directory, ReactorFrameCodec codec, AtomicReplacement replacement) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.codec = Objects.requireNonNull(codec, "codec");
        this.replacement = Objects.requireNonNull(replacement, "replacement");
    }

    @Override
    public Optional<ReactorPersistState> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        synchronized (lockFor(file)) {
            try {
                return Optional.of(codec.decode(Files.readAllBytes(file)));
            } catch (NoSuchFileException absent) {
                return Optional.empty();
            } catch (IOException failed) {
                throw new UncheckedIOException("failed to read " + file, failed);
            }
        }
    }

    @Override
    public void save(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        Path file = shipFile(state.ship());
        synchronized (lockFor(file)) {
            write(file, codec.encode(state));
        }
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        synchronized (lockFor(file)) {
            try {
                Files.deleteIfExists(file);
                // The fixed staging name earlier builds used; never matched by loadAll's glob.
                Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
            } catch (IOException e) {
                throw new UncheckedIOException("failed to delete reactor file " + file, e);
            }
        }
    }

    @Override
    public List<ReactorPersistState> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<ReactorPersistState> states = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                synchronized (lockFor(file)) {
                    try {
                        states.add(codec.decode(Files.readAllBytes(file)));
                    } catch (NoSuchFileException retired) {
                        // Retired after the directory was listed.
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list reactor files in " + directory, e);
        }
        return List.copyOf(states);
    }

    private Path shipFile(ShipKey ship) {
        return directory.resolve(SHIP_PREFIX + ship.value() + SHIP_SUFFIX);
    }

    private void write(Path file, byte[] bytes) {
        Path temp = null;
        IOException failure = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, file.getFileName() + ".", ".tmp");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            replacement.replace(temp, file);
        } catch (IOException e) {
            failure = e;
            throw new UncheckedIOException("failed to write " + file, e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException cleanup) {
                    if (failure != null) {
                        failure.addSuppressed(cleanup);
                    } else {
                        throw new UncheckedIOException("failed to clean reactor staging file " + temp, cleanup);
                    }
                }
            }
        }
    }

    private static Object[] fileLocks() {
        Object[] locks = new Object[64];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private static Object lockFor(Path file) {
        // Windows paths are case insensitive. Stripes avoid retaining a lock per historical ship.
        int hash = file.toString().toLowerCase(Locale.ROOT).hashCode();
        return FILE_LOCKS[Math.floorMod(hash, FILE_LOCKS.length)];
    }

    @FunctionalInterface
    interface AtomicReplacement {
        void replace(Path source, Path target) throws IOException;
    }
}
