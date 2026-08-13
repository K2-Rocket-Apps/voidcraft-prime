package dev.voidcraft.persistence.identity;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/**
 * A {@link ShipIdentityStore} backed by one plain file, written atomically.
 *
 * <p>{@link #save} writes to a sibling temporary file and then moves it onto the target with {@link
 * StandardCopyOption#ATOMIC_MOVE}, so a save that is interrupted — by a crash, a killed process, or
 * a full disk mid-write — either never touches the real file or replaces it in one indivisible
 * filesystem operation. There is no window in which the file is half-written. This is what the
 * architecture invariant "identity transitions are idempotent or recoverable after interruption"
 * means for the file on disk: recovery never has to reason about a partial write, because one cannot
 * exist.
 *
 * <p>{@link #load} never deletes or overwrites a file it cannot parse. A corrupt or future-schema
 * file is reported as an exception, preserved exactly as found, so an operator can inspect it instead
 * of Voidcraft silently discarding evidence of what went wrong.
 */
public final class FileShipIdentityStore implements ShipIdentityStore {

    private final Path file;
    private final ShipIdentityCodec codec;

    /**
     * @param file the file this store reads and writes; its parent directories are created on save if
     *     missing
     */
    public FileShipIdentityStore(Path file) {
        this(file, new ShipIdentityCodec());
    }

    FileShipIdentityStore(Path file, ShipIdentityCodec codec) {
        this.file = Objects.requireNonNull(file, "file");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public ShipIdentitySnapshot load() {
        if (!Files.exists(file)) {
            return ShipIdentitySnapshot.EMPTY;
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new CorruptShipIdentityDataException("failed to read ship identity file " + file, e);
        }
        return codec.decode(bytes);
    }

    @Override
    public void save(ShipIdentitySnapshot snapshot) {
        byte[] bytes = codec.encode(snapshot);
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to save ship identity to " + file, e);
        }
    }
}
