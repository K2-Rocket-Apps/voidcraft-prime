package dev.voidcraft.persistence.automation;

import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Restart-safe ship automation (ADR-0146 D6): one atomic file per ship under {@code <world>/voidcraft/automation/}.
 *
 * <p>Loaded once at start, straight into the book: a rule set holds no live state, so it needs no ship to be active
 * before it can be installed, and the engine runs nothing for a ship until she is. Saved from P10 when it changed and
 * on a clean shutdown; a ship nobody has touched has no file; a retired ship's file is deleted. A file that cannot be
 * read is renamed aside to {@code *.dat.unreadable} (or {@code -2}, {@code -3}, ...) so the next save cannot
 * overwrite it, and the ship starts with every switch on and no rules.
 */
public final class AutomationPersister {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private static final String UNREADABLE = ".unreadable";

    private final Path directory;
    private final AutomationFileCodec codec;

    /**
     * @param directory where the files live
     * @param codec their format
     */
    public AutomationPersister(Path directory, AutomationFileCodec codec) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    /**
     * Reads every stored ship into the book.
     *
     * @param book the book
     * @param onUnreadable told about each file set aside: its new name and why
     * @return how many ships were read
     */
    public int loadAll(ShipAutomationBook book, BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(book, "book");
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        if (!Files.exists(directory)) {
            return 0;
        }
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            files.forEach(found::add);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list automation files in " + directory, failure);
        }
        found.sort(java.util.Comparator.comparing(file -> file.getFileName().toString()));
        int loaded = 0;
        for (Path file : found) {
            try {
                AutomationFileCodec.Stored stored = codec.decode(Files.readAllBytes(file));
                if (!file.getFileName().toString().equals(PREFIX + stored.ship().value() + SUFFIX)) {
                    throw new UnreadableAutomationFileException("the file names ship " + stored.ship().value()
                            + " inside");
                }
                book.install(stored.ship(), stored.set());
                loaded++;
            } catch (UnreadableAutomationFileException refused) {
                onUnreadable.accept(setAside(file), refused);
            } catch (IOException failure) {
                onUnreadable.accept(file.getFileName().toString(),
                        new UncheckedIOException("failed to read " + file, failure));
            }
        }
        return loaded;
    }

    /**
     * Writes every ship whose automation changed and deletes retired ships' files.
     *
     * @param book the book
     * @return how many files were written or deleted
     */
    public int saveDirty(ShipAutomationBook book) {
        return save(book, book.dirtyShips());
    }

    /**
     * Writes every ship's automation, changed or not, and deletes retired ships' files: a clean shutdown.
     *
     * @param book the book
     * @return how many files were written or deleted
     */
    public int saveAll(ShipAutomationBook book) {
        Set<ShipKey> every = new LinkedHashSet<>(book.ships());
        every.addAll(book.dirtyShips());
        return save(book, every);
    }

    private int save(ShipAutomationBook book, Set<ShipKey> ships) {
        Objects.requireNonNull(book, "book");
        int written = 0;
        for (ShipKey ship : ships) {
            var set = book.of(ship);
            if (set.isEmpty()) {
                delete(ship);
            } else {
                write(file(ship), codec.encode(new AutomationFileCodec.Stored(ship, set)));
            }
            written++;
        }
        book.acknowledge(ships);
        Set<ShipKey> retired = book.retiredShips();
        for (ShipKey ship : retired) {
            delete(ship);
            written++;
        }
        book.acknowledgeRetired(retired);
        return written;
    }

    private void delete(ShipKey ship) {
        try {
            Path file = file(ship);
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to delete automation state", failure);
        }
    }

    private void write(Path destination, byte[] bytes) {
        try {
            Files.createDirectories(directory);
            Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to write automation state", failure);
        }
    }

    /** @return the name the file now has, or its own name when it could not be moved */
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
