package dev.voidcraft.persistence.ownership;

import dev.voidcraft.domain.ownership.OwnershipBook.ShipOwnership;
import dev.voidcraft.model.ship.ShipKey;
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

/**
 * One file per ship under {@code <world>/voidcraft/ownership}. A file this runtime cannot read is moved aside to
 * {@code .dat.unreadable} so the next save cannot overwrite the evidence.
 */
public final class FileOwnershipStore {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private final Path directory;

    /**
     * @param directory the ownership directory
     */
    public FileOwnershipStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /** @return every readable row, after quarantining the ones that are not */
    public List<ShipOwnership> loadAll() {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            files.forEach(found::add);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list ownership files in " + directory, failure);
        }
        found.sort(Comparator.comparing(file -> file.getFileName().toString()));
        List<ShipOwnership> rows = new ArrayList<>();
        for (Path file : found) {
            try {
                rows.add(OwnershipCodec.decode(Files.readAllBytes(file)));
            } catch (CorruptOwnershipException | IOException refused) {
                setAside(file);
            }
        }
        return List.copyOf(rows);
    }

    /**
     * @param row the row to write
     */
    public void save(ShipOwnership row) {
        Objects.requireNonNull(row, "row");
        write(file(row.ship()), OwnershipCodec.encode(row));
    }

    /**
     * @param ship the key whose file goes away
     */
    public void delete(ShipKey ship) {
        try {
            Path file = file(Objects.requireNonNull(ship, "ship"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete ownership", failure);
        }
    }

    private void write(Path destination, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write ownership", failure);
        }
    }

    private static void setAside(Path file) {
        String name = file.getFileName().toString();
        Path aside = file.resolveSibling(name + ".unreadable");
        for (int index = 2; Files.exists(aside); index++) {
            aside = file.resolveSibling(name + ".unreadable-" + index);
        }
        try {
            Files.move(file, aside, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            // The unreadable file stays where it is. The next save uses a different name only after a move.
        }
    }

    /**
     * Deletes files for ships that are no longer in the book.
     *
     * @param live the ship keys still held
     */
    public void retain(java.util.Set<Long> live) {
        if (!java.nio.file.Files.exists(directory)) {
            return;
        }
        try (java.nio.file.DirectoryStream<Path> files = java.nio.file.Files.newDirectoryStream(directory,
                "ship-*.dat")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                String number = name.substring("ship-".length(), name.length() - ".dat".length());
                long id;
                try {
                    id = Long.parseLong(number);
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (!live.contains(id)) {
                    delete(new ShipKey(id));
                }
            }
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException("failed to prune ownership files", failure);
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
