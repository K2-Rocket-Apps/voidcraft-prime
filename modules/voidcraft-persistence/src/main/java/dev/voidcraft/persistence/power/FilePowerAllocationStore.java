package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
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
 * One directory of {@code ship-<key>.dat} allocation files. Saves write a uniquely named sibling
 * staging file, force it, atomically move it onto the target and force the directory where the
 * platform allows it (Windows refuses to open a directory; its rename is already durable). Load
 * never deletes a file it cannot parse.
 */
public final class FilePowerAllocationStore implements PowerAllocationStore {

    private static final String SHIP_PREFIX = "ship-";
    private static final String SHIP_SUFFIX = ".dat";

    /** How the directory is forced after a move; a test injects Windows' refusal. */
    @FunctionalInterface
    interface DirectoryForce {
        void force(Path directory) throws IOException;
    }

    private static final DirectoryForce PLATFORM = directory -> {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    };

    private final Path directory;
    private final PowerAllocationFrameCodec codec;
    private final DirectoryForce directoryForce;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for every file
     */
    public FilePowerAllocationStore(Path directory, PowerAllocationFrameCodec codec) {
        this(directory, codec, PLATFORM);
    }

    FilePowerAllocationStore(Path directory, PowerAllocationFrameCodec codec, DirectoryForce directoryForce) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.codec = Objects.requireNonNull(codec, "codec");
        this.directoryForce = Objects.requireNonNull(directoryForce, "directoryForce");
    }

    @Override
    public Optional<PowerAllocationPersistState> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(codec.decode(read(file)));
    }

    @Override
    public void save(PowerAllocationPersistState state) {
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
            throw new UncheckedIOException("failed to delete allocation file " + file, e);
        }
    }

    @Override
    public List<PowerAllocationPersistState> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<PowerAllocationPersistState> states = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, SHIP_PREFIX + "*" + SHIP_SUFFIX)) {
            for (Path file : stream) {
                states.add(codec.decode(read(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list allocation files in " + directory, e);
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
        Path temp = null;
        IOException failure = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, file.getFileName() + ".", ".tmp");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            FileReplace.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            temp = null;
            try {
                directoryForce.force(directory);
            } catch (IOException | UnsupportedOperationException notSupported) {
                // Windows cannot open a directory as a channel (AccessDeniedException); its rename is durable.
            }
        } catch (IOException e) {
            failure = e;
            throw new UncheckedIOException("failed to write " + file, e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException cleanup) {
                    if (failure != null) {
                        failure.addSuppressed(cleanup);
                    }
                }
            }
        }
    }
}
