package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewShipSnapshot;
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

/** Atomic per-ship crew files; unreadable files remain in place. */
public final class FileCrewStore implements CrewStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private final Path directory;
    private final CrewCodec codec;

    /**
     * @param directory where the files live
     * @param codec their format
     */
    public FileCrewStore(Path directory, CrewCodec codec) {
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
                } catch (CorruptCrewDataException | UnsupportedCrewSchemaException unreadable) {
                    result.add(StoredShip.unreadable(name, unreadable));
                } catch (IOException failure) {
                    result.add(StoredShip.unreadable(name, new UncheckedIOException("failed to read " + file,
                            failure)));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list crew files in " + directory, failure);
        }
        result.sort(java.util.Comparator.comparing(StoredShip::file));
        return List.copyOf(result);
    }

    @Override
    public void save(CrewShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            delete(snapshot.ship());
            return;
        }
        try {
            Files.createDirectories(directory);
            Path destination = file(snapshot.ship());
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, codec.encode(snapshot), StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write crew state", failure);
        }
    }

    @Override
    public void delete(ShipKey ship) {
        try {
            Path file = file(Objects.requireNonNull(ship, "ship"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete crew state", failure);
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
