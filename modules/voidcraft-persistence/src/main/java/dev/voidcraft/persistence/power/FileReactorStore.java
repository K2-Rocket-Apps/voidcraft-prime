package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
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
 * One directory of {@code ship-<key>.dat} reactor files. Saves write a sibling temp file and
 * atomically move it onto the target. Load never deletes a file it cannot parse.
 */
public final class FileReactorStore implements ReactorStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    private final Path directory;
    private final ReactorFrameCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FileReactorStore(Path directory, ReactorFrameCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<ReactorPersistState> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decode(read(file)));
    }

    @Override
    public Optional<ReactorPersistState> loadForTransfer(ShipKey ship) {
        Path file = shipFile(Objects.requireNonNull(ship, "ship"));
        try (var input = Files.newInputStream(file)) {
            return Optional.of(ReactorCheckpointCodec.decodeFile(
                    input.readNBytes(ReactorCheckpointCodec.MAX_BYTES + 1), ship));
        } catch (java.nio.file.NoSuchFileException absent) {
            return Optional.empty();
        } catch (IOException failure) {
            throw new UncheckedIOException("cannot inspect reactor participant file " + file, failure);
        }
    }

    @Override
    public void save(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        write(shipFile(state.ship()), codec.encode(state));
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException e) {
            throw new UncheckedIOException("failed to delete reactor file " + file, e);
        }
    }

    @Override
    public List<ReactorPersistState> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<ReactorPersistState> states = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                states.add(codec.decode(read(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list reactor files in " + directory, e);
        }
        return List.copyOf(states);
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
            Files.write(temp, bytes,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, file,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write " + file, e);
        }
    }
}
