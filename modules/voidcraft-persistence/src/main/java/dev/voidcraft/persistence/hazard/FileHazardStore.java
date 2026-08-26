package dev.voidcraft.persistence.hazard;

import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Atomic per-ship files; unreadable files remain in place for a compatible future build. */
public final class FileHazardStore implements HazardStore {
    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private final Path directory;
    private final HazardCodec codec;

    public FileHazardStore(Path directory, HazardCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public List<StoredShip> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<StoredShip> result = new ArrayList<>();
        try (DirectoryStream<Path> files =
                Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            for (Path file : files) {
                try {
                    result.add(StoredShip.loaded(
                            file.getFileName().toString(), codec.decode(Files.readAllBytes(file))));
                } catch (CorruptHazardDataException | UnsupportedHazardSchemaException | IOException failure) {
                    result.add(StoredShip.unreadable(file.getFileName().toString(),
                            failure instanceof RuntimeException runtime
                                    ? runtime
                                    : new UncheckedIOException("failed to read " + file, (IOException) failure)));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list hazard files in " + directory, failure);
        }
        return List.copyOf(result);
    }

    @Override
    public void save(HazardShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            delete(snapshot.ship());
            return;
        }
        try {
            Files.createDirectories(directory);
            Path destination = file(snapshot.ship());
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(
                    temporary,
                    codec.encode(snapshot),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write hazard state", failure);
        }
    }

    @Override
    public void delete(ShipKey ship) {
        try {
            Files.deleteIfExists(file(Objects.requireNonNull(ship, "ship")));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete hazard state", failure);
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
