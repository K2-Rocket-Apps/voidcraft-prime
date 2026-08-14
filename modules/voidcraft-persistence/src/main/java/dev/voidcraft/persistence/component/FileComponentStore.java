package dev.voidcraft.persistence.component;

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
 * A {@link ComponentStore} backed by one directory: {@code catalog.dat} plus {@code ship-<key>.dat}
 * per ship.
 *
 * <p>Each save writes a sibling temporary file and moves it onto the target with
 * {@link StandardCopyOption#ATOMIC_MOVE}, so an interrupted write never leaves a half-written
 * catalog or ship file. Load never deletes a file it cannot parse.
 */
public final class FileComponentStore implements ComponentStore {

    private static final String CATALOG_FILE = "catalog.dat";
    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    private final Path directory;
    private final ComponentCodec codec;

    /**
     * @param directory the directory this store reads and writes; created on first save if missing
     * @param codec the codec used for every file
     */
    public FileComponentStore(Path directory, ComponentCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public ComponentCatalogSnapshot loadCatalog() {
        Path file = directory.resolve(CATALOG_FILE);
        if (!Files.exists(file)) {
            return ComponentCatalogSnapshot.EMPTY;
        }
        return codec.decodeCatalog(read(file));
    }

    @Override
    public void saveCatalog(ComponentCatalogSnapshot snapshot) {
        write(directory.resolve(CATALOG_FILE), codec.encodeCatalog(snapshot));
    }

    @Override
    public Optional<ComponentShipSnapshot> loadShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decodeShip(read(file)));
    }

    @Override
    public void saveShip(ComponentShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        write(shipFile(snapshot.ship()), codec.encodeShip(snapshot));
    }

    @Override
    public void deleteShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException e) {
            throw new UncheckedIOException("failed to delete component file " + file, e);
        }
    }

    @Override
    public List<ShipKey> listShips() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<ShipKey> ships = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                String value = name.substring(SHIP_PREFIX.length(), name.length() - SHIP_SUFFIX.length());
                try {
                    ships.add(new ShipKey(Long.parseLong(value)));
                } catch (IllegalArgumentException e) {
                    throw new CorruptComponentDataException("unreadable component ship file name " + name, e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list component files in " + directory, e);
        }
        return List.copyOf(ships);
    }

    private Path shipFile(ShipKey ship) {
        return directory.resolve(SHIP_PREFIX + ship.value() + SHIP_SUFFIX);
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new CorruptComponentDataException("failed to read component file " + file, e);
        }
    }

    private void write(Path file, byte[] bytes) {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(directory);
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to save component file " + file, e);
        }
    }
}
