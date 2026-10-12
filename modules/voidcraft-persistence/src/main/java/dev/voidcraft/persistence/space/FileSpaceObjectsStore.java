package dev.voidcraft.persistence.space;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;

/**
 * One {@code space-objects.dat} per world, beside {@code space.dat}. It saves exactly as
 * {@link FileSpaceStore} does: a sibling temporary file moved atomically onto the target, so a crash
 * mid-write leaves the previous file intact. Load never deletes a file it cannot parse, because a
 * corrupt pin is something to investigate and not something to replace with a fresh seed that would
 * silently re-place every object in the world.
 *
 * <p>The temporary file is forced to the disk before it is moved, so a crash cannot leave a renamed file
 * whose bytes were never written.
 */
public final class FileSpaceObjectsStore implements SpaceObjectsStore {

    private static final String FILE_NAME = "space-objects.dat";

    private final Path directory;
    private final SpaceObjectsCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec for the file
     */
    public FileSpaceObjectsStore(Path directory, SpaceObjectsCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<SpaceObjectsSnapshot> load() {
        Path file = objectsFile();
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(codec.decode(Files.readAllBytes(file)));
        } catch (IOException e) {
            throw new UncheckedIOException("failed to read " + file, e);
        }
    }

    @Override
    public void save(SpaceObjectsSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Path file = objectsFile();
        try {
            Files.createDirectories(directory);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(codec.encode(snapshot));
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                // The bytes are on the disk before the move makes them the file: a crash between the two
                // leaves the previous file, not a renamed empty one.
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write " + file, e);
        }
    }

    private Path objectsFile() {
        return directory.resolve(FILE_NAME);
    }
}
