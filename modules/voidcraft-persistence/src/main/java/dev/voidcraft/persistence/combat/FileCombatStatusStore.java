package dev.voidcraft.persistence.combat;

import dev.voidcraft.model.combat.ShipCombatRecord;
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

/**
 * One file per ship, {@code ship-<id>.dat}, written to a temporary file and moved into place
 * atomically. An unreadable file is left where it is for a compatible build to read, never
 * overwritten with a guess (the hazard store's rule).
 */
public final class FileCombatStatusStore implements CombatStatusStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private final Path directory;
    private final CombatStatusCodec codec;

    /**
     * @param directory {@code <world>/voidcraft/combat-status}
     * @param codec the codec
     */
    public FileCombatStatusStore(Path directory, CombatStatusCodec codec) {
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
                try {
                    ShipCombatRecord record = codec.decode(Files.readAllBytes(file));
                    String expected = PREFIX + record.ship().value() + SUFFIX;
                    if (!expected.equals(file.getFileName().toString())) {
                        throw new CorruptCombatStatusDataException(
                                file.getFileName() + " holds the record of " + record.ship());
                    }
                    result.add(StoredShip.loaded(file.getFileName().toString(), record));
                } catch (CorruptCombatStatusDataException | UnsupportedCombatStatusSchemaException failure) {
                    result.add(StoredShip.unreadable(file.getFileName().toString(), failure));
                } catch (IOException failure) {
                    result.add(StoredShip.unreadable(file.getFileName().toString(),
                            new UncheckedIOException("failed to read " + file, failure)));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list combat status files in " + directory, failure);
        }
        return List.copyOf(result);
    }

    @Override
    public void save(ShipCombatRecord record) {
        Objects.requireNonNull(record, "record");
        try {
            Files.createDirectories(directory);
            Path destination = file(record.ship());
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, codec.encode(record), StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write combat status", failure);
        }
    }

    @Override
    public void delete(ShipKey ship) {
        try {
            Files.deleteIfExists(file(Objects.requireNonNull(ship, "ship")));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete combat status", failure);
        }
    }

    /**
     * The ship a file in this store is named for.
     *
     * @param name a file name
     * @return the ship, empty when the name is not one this store writes
     */
    public static java.util.Optional<ShipKey> shipNamedBy(String name) {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new ShipKey(
                    Long.parseLong(name.substring(PREFIX.length(), name.length() - SUFFIX.length()))));
        } catch (IllegalArgumentException malformed) {
            return java.util.Optional.empty();
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
