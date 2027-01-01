package dev.voidcraft.persistence.tractor;

import dev.voidcraft.domain.tractor.TractorSettingsBook;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorShipSettings;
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
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Restart-safe tractor settings (tractor v2, plan section 1.4): one atomic file per ship under
 * {@code <world>/voidcraft/tractor/}, named {@code ship-<key>.dat}.
 *
 * <p>Loaded once at start into the system, which holds each emitter's switches until an emitter stands on that cell.
 * Saved from P10 when they changed and on a clean shutdown; a ship at her defaults has no file; a retired ship's file
 * is deleted. A save stages and forces a temporary file, moves it over the old one through {@link FileReplace}, then
 * forces the directory where the platform allows it: Windows refuses to open a directory as a channel, and its rename
 * is already durable (the owner's OS rule, ADR-0170 A6). A ship whose write fails stays dirty and is tried again next
 * save. A file that cannot be read is renamed aside to {@code *.dat.unreadable} (or {@code -2}, ...) so the next save
 * cannot overwrite it, and the ship starts at her defaults.
 */
public final class TractorSettingsPersister {

    private static final String PREFIX = "ship-";
    private static final String SUFFIX = ".dat";
    private static final String UNREADABLE = ".unreadable";

    /** Forces a directory's entries to disk. */
    @FunctionalInterface
    interface DirectoryForce {
        void force(Path directory) throws IOException;
    }

    /** Moves a staged file over the stored one. */
    @FunctionalInterface
    interface Replace {
        void replace(Path staged, Path stored) throws IOException;
    }

    private static final DirectoryForce PLATFORM_FORCE = directory -> {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    };

    /** The platform's atomic replace. */
    static final Replace PLATFORM_REPLACE = FileReplace::atomically;

    /**
     * What one save did.
     *
     * @param written files written or deleted
     * @param failures ships whose write failed, still dirty
     */
    public record SaveResult(int written, List<ShipKey> failures) {
        public SaveResult {
            failures = List.copyOf(failures);
        }
    }

    private final Path directory;
    private final TractorSettingsFileCodec codec;
    private final DirectoryForce directoryForce;
    private final Replace replace;

    /**
     * @param directory where the files live, created on the first save
     * @param codec their format
     */
    public TractorSettingsPersister(Path directory, TractorSettingsFileCodec codec) {
        this(directory, codec, PLATFORM_FORCE, PLATFORM_REPLACE);
    }

    TractorSettingsPersister(Path directory, TractorSettingsFileCodec codec, DirectoryForce directoryForce,
            Replace replace) {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        this.codec = Objects.requireNonNull(codec, "codec");
        this.directoryForce = Objects.requireNonNull(directoryForce, "directoryForce");
        this.replace = Objects.requireNonNull(replace, "replace");
    }

    /**
     * Reads every stored ship into the book.
     *
     * @param book the book
     * @param onUnreadable told about each file set aside (its new name) and why
     * @return how many ships were read
     */
    public int loadAll(TractorSettingsBook book, BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(book, "book");
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, PREFIX + "*" + SUFFIX)) {
            files.forEach(found::add);
        } catch (IOException failure) {
            throw new UncheckedIOException("failed to list tractor settings in " + directory, failure);
        }
        found.sort(Comparator.comparing(file -> file.getFileName().toString()));
        int loaded = 0;
        for (Path file : found) {
            try {
                TractorSettingsFileCodec.Stored stored = codec.decode(Files.readAllBytes(file));
                if (!file.getFileName().toString().equals(PREFIX + stored.ship().value() + SUFFIX)) {
                    throw new UnreadableTractorSettingsException("the file names ship " + stored.ship().value()
                            + " inside");
                }
                book.installSettings(stored.ship(), stored.settings());
                loaded++;
            } catch (UnreadableTractorSettingsException refused) {
                onUnreadable.accept(setAside(file), refused);
            } catch (IOException failure) {
                onUnreadable.accept(file.getFileName().toString(),
                        new UncheckedIOException("failed to read " + file, failure));
            }
        }
        return loaded;
    }

    /**
     * Writes every ship whose settings changed and deletes retired ships' files.
     *
     * @param book the book
     * @return what was written, and which ships failed
     */
    public SaveResult saveDirty(TractorSettingsBook book) {
        return save(book, book.dirtySettings());
    }

    /**
     * Writes every ship's settings, changed or not, and deletes retired ships' files: a clean shutdown.
     *
     * @param book the book
     * @return what was written, and which ships failed
     */
    public SaveResult saveAll(TractorSettingsBook book) {
        Set<ShipKey> every = new LinkedHashSet<>(book.settingsShips());
        every.addAll(book.dirtySettings());
        return save(book, every);
    }

    private SaveResult save(TractorSettingsBook book, Set<ShipKey> ships) {
        Objects.requireNonNull(book, "book");
        int written = 0;
        Set<ShipKey> stored = new LinkedHashSet<>();
        List<ShipKey> failures = new ArrayList<>();
        for (ShipKey ship : ships) {
            TractorShipSettings settings = book.settingsOf(ship);
            try {
                if (settings.isDefault()) {
                    delete(ship);
                } else {
                    write(file(ship), codec.encode(ship, settings));
                }
                stored.add(ship);
                written++;
            } catch (IOException failure) {
                failures.add(ship);
            }
        }
        book.acknowledgeSettings(stored);
        Set<ShipKey> gone = new LinkedHashSet<>();
        for (ShipKey ship : book.retiredSettings()) {
            try {
                delete(ship);
                gone.add(ship);
                written++;
            } catch (IOException failure) {
                failures.add(ship);
            }
        }
        book.acknowledgeRetiredSettings(gone);
        return new SaveResult(written, failures);
    }

    private void delete(ShipKey ship) throws IOException {
        Path file = file(ship);
        Files.deleteIfExists(file);
        Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
    }

    private void write(Path destination, byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        Path temporary = destination.resolveSibling(destination.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        try {
            replace.replace(temporary, destination);
        } catch (IOException refused) {
            Files.deleteIfExists(temporary);
            throw refused;
        }
        try {
            directoryForce.force(directory);
        } catch (IOException | UnsupportedOperationException notSupported) {
            // Windows cannot open a directory as a channel (AccessDeniedException); its rename is durable.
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
            FileReplace.move(file, aside, StandardCopyOption.ATOMIC_MOVE);
            return aside.getFileName().toString();
        } catch (IOException failure) {
            return name;
        }
    }

    private Path file(ShipKey ship) {
        return directory.resolve(PREFIX + ship.value() + SUFFIX);
    }
}
