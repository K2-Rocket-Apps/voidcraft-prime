package dev.voidcraft.persistence.shield;

import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * One directory of {@code ship-<key>.dat} shield files. Saves write a sibling temp file and
 * atomically move it onto the target. Staging files are unique and closed before replacement;
 * reads, saves and retirement deletes share bounded JVM-wide path locks, including across store
 * instances. Load never deletes a file it cannot parse. Unsupported atomic replacement fails
 * safely: a non-atomic Windows move can delete the last good destination before it fails.
 */
public final class FileShieldStore implements ShieldStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";
    private static final Object[] FILE_LOCKS = fileLocks();

    private final Path directory;
    private final ShieldCodec codec;
    private final AtomicReplacement replacement;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FileShieldStore(Path directory, ShieldCodec codec) {
        this(directory, codec, (source, target) -> Files.move(
                source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    FileShieldStore(Path directory, ShieldCodec codec, AtomicReplacement replacement) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.codec = Objects.requireNonNull(codec, "codec");
        this.replacement = Objects.requireNonNull(replacement, "replacement");
    }

    @Override
    public Optional<ShieldBankSnapshot> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        synchronized (lockFor(file)) {
            try {
                return Optional.of(codec.decode(Files.readAllBytes(file)));
            } catch (java.nio.file.NoSuchFileException absent) {
                return Optional.empty();
            } catch (IOException failed) {
                throw new UncheckedIOException("failed to read " + file, failed);
            }
        }
    }

    @Override
    public void save(ShieldBankSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Path file = shipFile(snapshot.ship());
        synchronized (lockFor(file)) {
            write(file, codec.encode(snapshot));
        }
    }

    @Override
    public Optional<ShieldBankSnapshot> loadForTransfer(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        synchronized (lockFor(file)) {
            try (var input = Files.newInputStream(file)) {
                byte[] bytes = input.readNBytes(ShieldCheckpointCodec.MAX_BYTES + 1);
                return Optional.of(ShieldCheckpointCodec.decodeFile(bytes, ship));
            } catch (java.nio.file.NoSuchFileException absent) {
                return Optional.empty();
            } catch (IOException failed) {
                throw new UncheckedIOException("cannot inspect shield participant file " + file, failed);
            }
        }
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        synchronized (lockFor(file)) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new UncheckedIOException("failed to delete shield file " + file, e);
            }
        }
    }

    @Override
    public List<ShieldBankSnapshot> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<ShieldBankSnapshot> snapshots = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                synchronized (lockFor(file)) {
                    // A retirement may have happened after directory enumeration.
                    try {
                        snapshots.add(codec.decode(Files.readAllBytes(file)));
                    } catch (java.nio.file.NoSuchFileException retired) {
                        continue;
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list shield files in " + directory, e);
        }
        return List.copyOf(snapshots);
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
                        throw new UncheckedIOException("failed to clean shield staging file " + temp, cleanup);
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
