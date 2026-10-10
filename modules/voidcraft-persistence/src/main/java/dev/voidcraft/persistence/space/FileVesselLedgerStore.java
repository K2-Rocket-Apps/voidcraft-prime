package dev.voidcraft.persistence.space;

import dev.voidcraft.model.content.VesselLedgerSnapshot;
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
 * One {@code space-vessels.dat} per world, beside {@code space-objects.dat}. It saves as
 * {@link FileSpaceObjectsStore} does: a sibling temporary file, forced to the disk, then moved atomically onto the
 * target, so a crash mid-write leaves the previous file intact. Load never deletes a file it cannot parse: a ledger
 * nobody can read is something to investigate, and replacing it with an empty one would make every vessel look as if
 * it had never been built.
 */
public final class FileVesselLedgerStore implements VesselLedgerStore {

    private static final String FILE_NAME = "space-vessels.dat";

    private final Path directory;
    private final VesselLedgerCodec codec;

    /**
     * @param directory created on first save if missing
     * @param codec the codec for the file
     */
    public FileVesselLedgerStore(Path directory, VesselLedgerCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<VesselLedgerSnapshot> load() {
        Path file = ledgerFile();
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
    public void save(VesselLedgerSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        Path file = ledgerFile();
        try {
            Files.createDirectories(directory);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(codec.encode(snapshot));
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to write " + file, e);
        }
    }

    private Path ledgerFile() {
        return directory.resolve(FILE_NAME);
    }
}
