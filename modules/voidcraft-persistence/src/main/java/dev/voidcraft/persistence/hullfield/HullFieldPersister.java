package dev.voidcraft.persistence.hullfield;

import dev.voidcraft.model.hullfield.HullFieldSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Restart-safe hull fields (ADR-0148 D10): one atomic file per ship under {@code <world>/voidcraft/hull-fields/}.
 *
 * <p>Loaded once at start and staged for each ship until she is live; written when a ship's state changed and on a
 * clean shutdown; a retired ship's file is deleted. A file that cannot be read is renamed aside to
 * {@code *.dat.unreadable} (or {@code -2}, ...) so the next save cannot overwrite it, and its ship is reported as
 * having lost its stored state: the field system trusts none of its fields, every field block removes itself, and
 * the ship's durable breaches are sealed again.
 */
public final class HullFieldPersister {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private static final String UNREADABLE = ".unreadable";

    private final Path directory;
    private final HullFieldFileCodec codec;

    /**
     * @param directory where the files live
     * @param codec their format
     */
    public HullFieldPersister(Path directory, HullFieldFileCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    /**
     * Reads every stored ship.
     *
     * @param install told each readable ship's state
     * @param lost told each ship whose file had to be set aside
     * @param onUnreadable told about each file set aside: its new name and why
     * @return how many ships were read
     */
    public int loadAll(Consumer<HullFieldSnapshot> install, Consumer<ShipKey> lost,
            BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(install, "install");
        Objects.requireNonNull(lost, "lost");
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        if (!Files.exists(directory)) {
            return 0;
        }
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            files.forEach(found::add);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list hull field files in " + directory, failure);
        }
        found.sort(java.util.Comparator.comparing(file -> file.getFileName().toString()));
        int loaded = 0;
        for (Path file : found) {
            String name = file.getFileName().toString();
            try {
                HullFieldSnapshot stored = codec.decode(Files.readAllBytes(file));
                if (!name.equals(PREFIX + stored.ship().value() + SUFFIX)) {
                    throw new UnreadableHullFieldFileException("the file names ship " + stored.ship().value()
                            + " inside");
                }
                install.accept(stored);
                loaded++;
            } catch (UnreadableHullFieldFileException refused) {
                shipOf(name).ifPresent(lost);
                onUnreadable.accept(setAside(file), refused);
            } catch (IOException failure) {
                onUnreadable.accept(name, new UncheckedIOException("failed to read " + file, failure));
            }
        }
        return loaded;
    }

    /**
     * Writes these ships' states and deletes these retired ships' files.
     *
     * @param snapshots the states to write
     * @param retired the ships to delete
     * @return files written or deleted
     */
    public int save(Collection<HullFieldSnapshot> snapshots, Collection<ShipKey> retired) {
        int written = 0;
        for (HullFieldSnapshot snapshot : snapshots) {
            // One ship whose state cannot be encoded must not cost every other ship in the batch its write, nor the
            // retired ships their deletion.
            try {
                write(file(snapshot.ship()), codec.encode(snapshot));
                written++;
            } catch (RuntimeException unwritable) {
                synchronized (failures) {
                    if (failures.size() < MAX_FAILURES) {
                        failures.add(snapshot.ship() + ": " + unwritable.getMessage());
                    }
                }
            }
        }
        for (ShipKey ship : retired) {
            delete(ship);
            written++;
        }
        return written;
    }

    /**
     * The ships whose state could not be written since this was last asked, each with why, for the caller to log.
     *
     * @return the failures, oldest first, at most {@value #MAX_FAILURES}
     */
    public java.util.List<String> drainFailures() {
        synchronized (failures) {
            java.util.List<String> out = java.util.List.copyOf(failures);
            failures.clear();
            return out;
        }
    }

    private static final int MAX_FAILURES = 64;
    private final java.util.List<String> failures = new java.util.ArrayList<>();

    private static java.util.Optional<ShipKey> shipOf(String name) {
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new ShipKey(
                    Long.parseLong(name.substring(PREFIX.length(), name.length() - SUFFIX.length()))));
        } catch (RuntimeException notAShip) {
            return java.util.Optional.empty();
        }
    }

    private void delete(ShipKey ship) {
        try {
            Path file = file(ship);
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete hull field state", failure);
        }
    }

    private void write(Path destination, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write hull field state", failure);
        }
    }

    private static String setAside(Path file) {
        String name = file.getFileName().toString();
        Path aside = file.resolveSibling(name + UNREADABLE);
        for (int index = 2; Files.exists(aside); index++) {
            aside = file.resolveSibling(name + UNREADABLE + "-" + index);
        }
        try {
            Files.move(file, aside, StandardCopyOption.ATOMIC_MOVE);
            return aside.getFileName().toString();
        } catch (IOException failure) {
            return name;
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
