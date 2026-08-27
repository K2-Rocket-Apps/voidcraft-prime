package dev.voidcraft.persistence.repair;

import dev.voidcraft.model.repair.RepairShipSnapshot;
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

/** Atomic per-ship repair task files; unreadable files remain in place. */
public final class FileRepairTaskStore implements RepairTaskStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private final Path directory;
    private final RepairTaskCodec codec;

    public FileRepairTaskStore(Path directory, RepairTaskCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public List<StoredShip> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<StoredShip> result = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                try {
                    result.add(StoredShip.loaded(name, codec.decode(Files.readAllBytes(file))));
                } catch (CorruptRepairTaskDataException
                        | UnsupportedRepairTaskSchemaException
                        | IOException failure) {
                    RuntimeException wrapped = failure instanceof RuntimeException runtime
                            ? runtime
                            : new UncheckedIOException("failed to read " + file, (IOException) failure);
                    result.add(StoredShip.unreadable(name, wrapped));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list repair task files in " + directory, failure);
        }
        return List.copyOf(result);
    }

    @Override
    public void save(RepairShipSnapshot snapshot) {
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
            throw new UncheckedIOException("failed to write repair task state", failure);
        }
    }

    @Override
    public void delete(ShipKey ship) {
        try {
            Path file = file(Objects.requireNonNull(ship, "ship"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete repair task state", failure);
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
