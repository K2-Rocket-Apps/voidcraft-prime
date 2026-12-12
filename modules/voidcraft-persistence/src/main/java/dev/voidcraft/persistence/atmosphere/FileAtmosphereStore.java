package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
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
import java.util.Optional;

/**
 * One directory of {@code ship-<key>.dat} breach files. Saves write a sibling temp file and
 * atomically move it onto the target. Load never deletes a file it cannot parse: an unreadable
 * ship is reported and left on disk for a build that understands it.
 */
public final class FileAtmosphereStore implements AtmosphereStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    private final Path directory;
    private final AtmosphereCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FileAtmosphereStore(Path directory, AtmosphereCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<AtmosphereShipSnapshot> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decode(read(file)));
    }

    @Override
    public void save(AtmosphereShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            // A ship with no breaches has nothing durable. Writing an empty file would leave a
            // repaired hull's record behind forever.
            delete(snapshot.ship());
            return;
        }
        write(shipFile(snapshot.ship()), codec.encode(snapshot));
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to delete atmosphere file " + file, failed);
        }
    }

    @Override
    public List<StoredShip> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<StoredShip> stored = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                try {
                    stored.add(StoredShip.loaded(name, codec.decode(read(file))));
                } catch (CorruptAtmosphereDataException
                        | UnsupportedAtmosphereSchemaException
                        | UncheckedIOException unreadable) {
                    stored.add(StoredShip.unreadable(name, unreadable));
                }
            }
        } catch (IOException failed) {
            throw new UncheckedIOException(
                    "failed to list atmosphere files in " + directory, failed);
        }
        return List.copyOf(stored);
    }

    private Path shipFile(ShipKey ship) {
        return directory.resolve(SHIP_PREFIX + ship.value() + SHIP_SUFFIX);
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to read " + file, failed);
        }
    }

    private void write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(
                    temp, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            FileReplace.move(
                    temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to write " + file, failed);
        }
    }
}
