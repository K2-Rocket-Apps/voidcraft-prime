package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewIdentities;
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
import java.util.Optional;

/**
 * Atomic per-ship crew files and one identity file. An unreadable ship or identity file is renamed aside to
 * {@code *.dat.unreadable} (or {@code .unreadable-2}, {@code -3}, ... when that is taken), so it is kept for a
 * build that can read it and the next save cannot overwrite it.
 */
public final class FileCrewStore implements CrewStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private static final String UNREADABLE = ".unreadable";
    private static final String IDENTITIES = "identities.dat";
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
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            files.forEach(found::add);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list crew files in " + directory, failure);
        }
        found.sort(java.util.Comparator.comparing(file -> file.getFileName().toString()));
        List<StoredShip> result = new ArrayList<>();
        for (Path file : found) {
            String name = file.getFileName().toString();
            RuntimeException unreadable;
            try {
                result.add(StoredShip.loaded(name, codec.decode(Files.readAllBytes(file))));
                continue;
            } catch (CorruptCrewDataException | UnsupportedCrewSchemaException refused) {
                unreadable = refused;
            } catch (IOException failure) {
                unreadable = new UncheckedIOException("failed to read " + file, failure);
            }
            result.add(StoredShip.unreadable(setAside(file), unreadable));
        }
        return List.copyOf(result);
    }

    @Override
    public void save(CrewShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            delete(snapshot.ship());
            return;
        }
        write(file(snapshot.ship()), codec.encode(snapshot));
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

    @Override
    public Optional<CrewIdentities> loadIdentities() {
        Path file = directory.resolve(IDENTITIES);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        RuntimeException unreadable;
        try {
            return Optional.of(codec.decodeIdentities(Files.readAllBytes(file)));
        } catch (CorruptCrewDataException | UnsupportedCrewSchemaException refused) {
            unreadable = refused;
        } catch (IOException failure) {
            unreadable = new UncheckedIOException("failed to read " + file, failure);
        }
        throw new UnreadableCrewFileException(setAside(file), unreadable);
    }

    @Override
    public void saveIdentities(CrewIdentities identities) {
        write(directory.resolve(IDENTITIES), codec.encodeIdentities(Objects.requireNonNull(identities, "identities")));
    }

    private void write(Path destination, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write crew state", failure);
        }
    }

    /** @return the name the file now has, or its own name when it could not be moved */
    private static String setAside(Path file) {
        String name = file.getFileName().toString();
        Path aside = file.resolveSibling(name + UNREADABLE);
        for (int index = 2; Files.exists(aside); index++) {
            aside = file.resolveSibling(name + UNREADABLE + "-" + index);
        }
        try {
            Files.move(file, aside, StandardCopyOption.ATOMIC_MOVE);
            return aside.getFileName().toString();
        } catch (IOException failure) {
            return name;
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
