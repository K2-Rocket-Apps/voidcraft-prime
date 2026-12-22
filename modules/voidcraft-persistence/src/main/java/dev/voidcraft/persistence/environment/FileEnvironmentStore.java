package dev.voidcraft.persistence.environment;

import dev.voidcraft.model.environment.CrewDoseCodec;
import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.EnvironmentStateCodec;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * One {@code ship-<key>.dat} file of environmental state per ship.
 *
 * <p>Saves write a sibling temp file, force it, and replace the target through {@link FileReplace}.
 * A file that will not decode is left where it is. The directory is created with
 * {@link Files#createDirectories}; nothing opens the directory itself, which is what Windows
 * refuses.
 */
public final class FileEnvironmentStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private static final Object[] LOCKS = locks();

    private final Path directory;
    private final Replacement replacement;
    /** What each file holds as this store last wrote it, so an unchanged ship costs no disk. */
    private final Map<Path, byte[]> written = new ConcurrentHashMap<>();

    /**
     * @param directory created on the first save if it is missing
     */
    public FileEnvironmentStore(Path directory) {
        this(directory, (source, target) -> FileReplace.move(
                source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    FileEnvironmentStore(Path directory, Replacement replacement) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.replacement = Objects.requireNonNull(replacement, "replacement");
    }

    /**
     * Writes every ship the book holds. A ship the book has forgotten is left on disk.
     *
     * @param book the book
     */
    /**
     * Restores every readable ship file into the book.
     *
     * <p>A missing directory loads nothing. A file that will not decode is named in
     * {@link LoadReport#refused()} and left byte for byte. The rest of the directory still loads.
     *
     * @param book the book to fill
     * @param tick the tick the restored sample clock starts at
     * @return how many ships loaded, and which files were refused
     */
    public LoadReport loadInto(ShipEnvironmentBook book, long tick) {
        Objects.requireNonNull(book, "book");
        if (!Files.isDirectory(directory)) {
            return new LoadReport(0, List.of());
        }
        int loaded = 0;
        List<Path> refused = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(path -> isShipFile(path.getFileName().toString())).toList()) {
                synchronized (lock(file)) {
                    try {
                        byte[] bytes = Files.readAllBytes(file);
                        EnvironmentStateCodec.Snapshot snapshot = EnvironmentStateCodec.decode(bytes);
                        String expected = PREFIX + snapshot.ship().value() + SUFFIX;
                        if (!expected.equals(file.getFileName().toString())) {
                            refused.add(file);
                            continue;
                        }
                        book.restore(snapshot.ship(), snapshot.thermal(), snapshot.dose(), tick);
                        loaded++;
                    } catch (RuntimeException | IOException failed) {
                        refused.add(file);
                    }
                }
            }
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to list " + directory, failed);
        }
        return new LoadReport(loaded, List.copyOf(refused));
    }

    /**
     * How a directory load went.
     *
     * @param loaded ships restored
     * @param refused files left byte for byte
     */
    public record LoadReport(int loaded, List<Path> refused) {
        public LoadReport {
            refused = List.copyOf(refused);
            if (loaded < 0) {
                throw new IllegalArgumentException("loaded must not be negative");
            }
        }
    }

    private static boolean isShipFile(String name) {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) {
            return false;
        }
        String key = name.substring(PREFIX.length(), name.length() - SUFFIX.length());
        if (key.isEmpty() || key.charAt(0) == '-') {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            if (!Character.isDigit(key.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public void saveAll(ShipEnvironmentBook book) {
        Objects.requireNonNull(book, "book");
        for (EnvironmentStateCodec.Snapshot record : book.records()) {
            save(record.ship(), record.thermal(), record.dose());
        }
    }

    /**
     * Reads one ship. An absent file is empty. A file that will not decode throws and is not deleted.
     *
     * @param ship the ship
     * @return the snapshot, or empty
     */
    /** The crew dose file, beside the ship files. */
    static final String CREW_FILE = "crew.dat";

    /**
     * Saved crew doses.
     *
     * @return each person's dose, empty when there is no file
     * @throws IllegalArgumentException on a newer or damaged file, which is left in place
     */
    public Map<UUID, CrewDoseState> loadCrew() {
        Path file = directory.resolve(CREW_FILE);
        synchronized (lock(file)) {
            try {
                return CrewDoseCodec.decode(Files.readAllBytes(file));
            } catch (java.nio.file.NoSuchFileException absent) {
                return Map.of();
            } catch (IOException failed) {
                throw new UncheckedIOException("failed to read " + file, failed);
            }
        }
    }

    /**
     * Atomically replaces the crew dose file.
     *
     * @param doses each person's dose
     */
    public void saveCrew(Map<UUID, CrewDoseState> doses) {
        Path file = directory.resolve(CREW_FILE);
        byte[] bytes = CrewDoseCodec.encode(doses);
        writeChanged(file, bytes);
    }

    public Optional<EnvironmentStateCodec.Snapshot> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = file(ship);
        synchronized (lock(file)) {
            try {
                return Optional.of(EnvironmentStateCodec.decode(Files.readAllBytes(file)));
            } catch (java.nio.file.NoSuchFileException absent) {
                return Optional.empty();
            } catch (IOException failed) {
                throw new UncheckedIOException("failed to read " + file, failed);
            }
        }
    }

    /**
     * Replaces one ship's file.
     *
     * @param ship the ship
     * @param thermal temperatures
     * @param dose representative dose
     */
    public void save(ShipKey ship, ShipThermalState thermal, CrewDoseState dose) {
        Path file = file(Objects.requireNonNull(ship, "ship"));
        byte[] bytes = EnvironmentStateCodec.encode(ship, thermal, dose);
        writeChanged(file, bytes);
    }

    /**
     * Deletes a retired ship's file.
     *
     * @param ship the ship
     */
    public void delete(ShipKey ship) {
        Path file = file(Objects.requireNonNull(ship, "ship"));
        synchronized (lock(file)) {
            written.remove(file);
            try {
                Files.deleteIfExists(file);
            } catch (IOException failed) {
                throw new UncheckedIOException("failed to delete " + file, failed);
            }
        }
    }

    private void writeChanged(Path file, byte[] bytes) {
        synchronized (lock(file)) {
            if (Arrays.equals(bytes, written.get(file))) {
                return;
            }
            write(file, bytes);
            written.put(file, bytes);
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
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
                        throw new UncheckedIOException("failed to clean environment staging file " + temp, cleanup);
                    }
                }
            }
        }
    }

    private static Object[] locks() {
        Object[] locks = new Object[64];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private static Object lock(Path file) {
        int hash = file.toString().toLowerCase(Locale.ROOT).hashCode();
        return LOCKS[Math.floorMod(hash, LOCKS.length)];
    }

    @FunctionalInterface
    interface Replacement {
        void replace(Path source, Path target) throws IOException;
    }
}
