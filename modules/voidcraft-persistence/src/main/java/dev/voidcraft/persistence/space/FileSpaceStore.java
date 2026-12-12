package dev.voidcraft.persistence.space;

import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.Optional;

/**
 * One {@code space.dat} file per world. Saves write a sibling temp file and atomically move it
 * onto the target, so a crash mid-write leaves the previous file intact rather than a truncated
 * one. Load never deletes a file it cannot parse — a corrupt registry is something to investigate,
 * not something to silently replace with an empty universe.
 */
public final class FileSpaceStore implements SpaceStore {

    private static final String FILE_NAME = "space.dat";

    private final Path directory;
    private final SpaceCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec used for the file
     */
    public FileSpaceStore(Path directory, SpaceCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<SpaceSnapshot> load() {
        Path file = spaceFile();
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
    public void save(SpaceSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Path file = spaceFile();
        try {
            Files.createDirectories(directory);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, codec.encode(snapshot),
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            FileReplace.move(temp, file,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write " + file, e);
        }
    }

    private Path spaceFile() {
        return directory.resolve(FILE_NAME);
    }
}
