package dev.voidcraft.persistence.damage;

import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Atomic one-file-per-ship damage store. Unreadable files are always left in place. */
public final class FileDamageStore implements DamageStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";

    private final Path directory;
    private final DamageCodec codec;

    public FileDamageStore(Path directory, DamageCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public Optional<DamageStateSnapshot> load(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        DamageStateSnapshot snapshot = codec.decode(read(file));
        requireFileOwner(file, ship, snapshot);
        return Optional.of(snapshot);
    }

    @Override
    public void save(DamageStateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        write(shipFile(snapshot.ship()), codec.encode(snapshot));
    }

    @Override
    public void delete(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Path file = shipFile(ship);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to delete damage file " + file, failed);
        }
    }

    @Override
    public List<DamageStateSnapshot> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream =
                Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            stream.forEach(files::add);
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to list damage files in " + directory, failed);
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));
        List<DamageStateSnapshot> snapshots = new ArrayList<>(files.size());
        for (Path file : files) {
            ShipKey owner = ownerFrom(file);
            DamageStateSnapshot snapshot = codec.decode(read(file));
            requireFileOwner(file, owner, snapshot);
            snapshots.add(snapshot);
        }
        return List.copyOf(snapshots);
    }

    private Path shipFile(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }

    private static byte[] read(Path file) {
        try {
            long size = Files.size(file);
            if (size > DamageCodec.MAX_FILE_BYTES) {
                throw new CorruptDamageDataException(
                        "damage file exceeds the bounded size: " + file);
            }
            return Files.readAllBytes(file);
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to read " + file, failed);
        }
    }

    private static ShipKey ownerFrom(Path file) {
        String name = file.getFileName().toString();
        String value = name.substring(PREFIX.length(), name.length() - SUFFIX.length());
        try {
            return new ShipKey(Long.parseLong(value));
        } catch (IllegalArgumentException malformed) {
            throw new CorruptDamageDataException("malformed damage filename " + file, malformed);
        }
    }

    private static void requireFileOwner(
            Path file, ShipKey owner, DamageStateSnapshot snapshot) {
        if (!snapshot.ship().equals(owner)) {
            throw new CorruptDamageDataException(
                    "damage file " + file + " contains ship " + snapshot.ship().value());
        }
    }

    private void write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(
                    temporary,
                    bytes,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            FileReplace.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
            throw new UncheckedIOException("failed to write " + file, failed);
        }
    }
}
