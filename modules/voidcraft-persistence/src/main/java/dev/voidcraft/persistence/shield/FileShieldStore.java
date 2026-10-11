package dev.voidcraft.persistence.shield;

import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One directory of {@code ship-<key>.dat} shield files. Saves write a sibling temp file and
 * atomically move it onto the target. Load never deletes a file it cannot parse.
 */
public final class FileShieldStore implements ShieldStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    private final Path directory;
    private final ShieldCodec codec;
    private final AtomicMover mover;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FileShieldStore(Path directory, ShieldCodec codec) {
        this(directory, codec, Files::move);
    }

    FileShieldStore(Path directory, ShieldCodec codec, AtomicMover mover) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.mover = Objects.requireNonNull(mover, "mover");
    }

    @FunctionalInterface
    interface AtomicMover {
        void move(Path source, Path target, CopyOption... options) throws IOException;
    }

    @Override
    public Optional<ShieldBankSnapshot> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decode(read(file)));
    }

    @Override
    public void save(ShieldBankSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        write(shipFile(snapshot.ship()), codec.encode(snapshot));
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException e) {
            throw new UncheckedIOException("failed to delete shield file " + file, e);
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
                snapshots.add(codec.decode(read(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list shield files in " + directory, e);
        }
        return List.copyOf(snapshots);
    }

    private Path shipFile(ShipKey ship) {
        return directory.resolve(SHIP_PREFIX + ship.value() + SHIP_SUFFIX);
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to read " + file, e);
        }
    }

    private void write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                mover.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AccessDeniedException transientDenial) {
                // Windows can briefly deny replacement while another process holds the target.
                // Retry once using the same written temp; never delete the valid target or sleep.
                mover.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write " + file, e);
        }
    }
}
