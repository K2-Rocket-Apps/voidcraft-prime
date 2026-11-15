package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerGraphPersistState;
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
 * One directory of {@code ship-<key>.dat} power files. Saves write a sibling temp file and
 * atomically move it onto the target. Load never deletes a file it cannot parse.
 */
public final class FilePowerStore implements PowerStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    private final Path directory;
    private final PowerCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FilePowerStore(Path directory, PowerCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<PowerGraphPersistState> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decode(read(file)));
    }

    @Override
    public Optional<PowerGraphPersistState> loadForTransfer(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return PowerCheckpointFiles.read(shipFile(ship))
                .map(bytes -> new PowerCheckpointCodec().graphFile(bytes, ship));
    }

    @Override
    public void save(PowerGraphPersistState state) {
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
            throw new UncheckedIOException("failed to delete power file " + file, e);
        }
    }

    @Override
    public List<PowerGraphPersistState> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<PowerGraphPersistState> states = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                states.add(codec.decode(read(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list power files in " + directory, e);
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
