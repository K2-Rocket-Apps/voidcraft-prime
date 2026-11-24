package dev.voidcraft.persistence.drone;

import dev.voidcraft.model.drone.DroneFleetSnapshot;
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

/** One {@code fleet-<ship>.dat} file per fitted ship, written through a temporary file and an atomic move. */
public final class FileDroneFleetStore implements DroneFleetStore {

    private static final String PREFIX = "fleet-";
    private static final String SUFFIX = ".dat";
    private final Path directory;
    private final DroneFleetCodec codec;

    public FileDroneFleetStore(Path directory, DroneFleetCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public List<StoredFleet> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<StoredFleet> result = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                try {
                    DroneFleetSnapshot decoded = codec.decode(Files.readAllBytes(file));
                    if (!file(decoded.ship()).getFileName().equals(file.getFileName())) {
                        throw new CorruptDroneFleetDataException("fleet carrier " + decoded.ship()
                                + " does not match filename " + name);
                    }
                    result.add(StoredFleet.loaded(name, decoded));
                } catch (CorruptDroneFleetDataException | UnsupportedDroneFleetSchemaException failure) {
                    result.add(StoredFleet.unreadable(name, failure));
                } catch (IOException failure) {
                    result.add(StoredFleet.unreadable(name, new UncheckedIOException("failed to read " + file,
                            failure)));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list drone fleet files in " + directory, failure);
        }
        return List.copyOf(result);
    }

    @Override
    public void save(DroneFleetSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        try {
            Files.createDirectories(directory);
            Path destination = file(snapshot.ship());
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, codec.encode(snapshot), StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write drone fleet state", failure);
        }
    }

    @Override
    public void delete(ShipKey ship) {
        try {
            Path file = file(Objects.requireNonNull(ship, "ship"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete drone fleet state", failure);
        }
    }

    /** Identifies the operator file to preserve even when none of its bytes can be decoded. */
    static java.util.Optional<ShipKey> carrierFromFilename(String name) {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) {
            return java.util.Optional.empty();
        }
        try {
            long value = Long.parseLong(name.substring(PREFIX.length(), name.length() - SUFFIX.length()));
            return java.util.Optional.of(new ShipKey(value));
        } catch (IllegalArgumentException invalid) {
            return java.util.Optional.empty();
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
