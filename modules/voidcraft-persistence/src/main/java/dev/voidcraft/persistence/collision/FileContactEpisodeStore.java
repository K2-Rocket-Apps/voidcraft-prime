package dev.voidcraft.persistence.collision;

import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The contact episode book on disk (Issue #647, A4): {@code <world>/voidcraft/collision/}.
 *
 * <ul>
 * <li>{@code generation}: the last boot generation, as decimal text. {@link #open} writes the next one to storage
 * before anything uses it, so no boot's episode identities or step marks can collide with an earlier boot's.</li>
 * <li>{@code ship-<key>.episodes}: one {@link ContactEpisodeCodec} shard per ship, holding the live episodes whose
 * participant A is that ship. Written to a temporary file and moved into place atomically; deleted when empty, so a
 * ship with no open episode leaves no file.</li>
 * </ul>
 *
 * <p>Reading never repairs. A shard that is corrupt, truncated, oversized or misnamed is renamed
 * {@code .unreadable} and skipped, so it blocks no other ship; a shard from a newer schema is left byte for byte and
 * its ship is {@linkplain Loaded#fenced fenced} for this boot (no episode involving it is opened or written). An
 * unreadable generation file refuses the store: collisions get no book this boot rather than reuse identities.
 */
public final class FileContactEpisodeStore {

    private static final Pattern SHARD = Pattern.compile("ship-(\\d+)\\.episodes");
    private static final String GENERATION = "generation";

    private final Path directory;
    private final long generation;

    private FileContactEpisodeStore(Path directory, long generation) {
        this.directory = directory;
        this.generation = generation;
    }

    /** What a boot read. */
    public record Loaded(List<EpisodeRecord> episodes, Set<ShipKey> fenced, List<String> lines) {
        public Loaded {
            episodes = List.copyOf(episodes);
            fenced = Set.copyOf(fenced);
            lines = List.copyOf(lines);
        }
    }

    /**
     * Opens the directory and takes this boot's generation.
     *
     * @param directory {@code <world>/voidcraft/collision}
     * @return the store
     * @throws IOException when the generation cannot be read or written
     */
    public static FileContactEpisodeStore open(Path directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        Files.createDirectories(directory);
        Path file = directory.resolve(GENERATION);
        long last = 0;
        if (Files.exists(file)) {
            String text = Files.readString(file, StandardCharsets.UTF_8).trim();
            try {
                last = Long.parseLong(text);
            } catch (NumberFormatException unreadable) {
                throw new IOException("collision generation file holds '" + text + "'", unreadable);
            }
            if (last < 0 || last == Long.MAX_VALUE) {
                throw new IOException("collision generation " + last + " out of range");
            }
        }
        long next = last + 1;
        writeAtomically(file, Long.toString(next).getBytes(StandardCharsets.UTF_8));
        return new FileContactEpisodeStore(directory, next);
    }

    /** @return this boot's generation */
    public long generation() {
        return generation;
    }

    /** @return the directory */
    public Path directory() {
        return directory;
    }

    /**
     * Reads every shard.
     *
     * @return the episodes, the fenced ships and what was found
     * @throws IOException when the directory cannot be listed
     */
    public Loaded load() throws IOException {
        List<EpisodeRecord> episodes = new ArrayList<>();
        Set<ShipKey> fenced = new TreeSet<>((left, right) -> Long.compare(left.value(), right.value()));
        List<String> lines = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> listing = Files.newDirectoryStream(directory, "ship-*.episodes")) {
            listing.forEach(files::add);
        }
        files.sort(null);
        for (Path file : files) {
            Matcher name = SHARD.matcher(file.getFileName().toString());
            if (!name.matches()) {
                setAside(file, "misnamed", lines);
                continue;
            }
            ShipKey ship;
            try {
                ship = new ShipKey(Long.parseLong(name.group(1)));
            } catch (RuntimeException misnamed) {
                setAside(file, "misnamed", lines);
                continue;
            }
            try {
                if (Files.size(file) > ContactEpisodeCodec.MAX_BYTES) {
                    setAside(file, "larger than " + ContactEpisodeCodec.MAX_BYTES + " bytes", lines);
                    continue;
                }
                List<EpisodeRecord> read = ContactEpisodeCodec.decode(ship, Files.readAllBytes(file));
                episodes.addAll(read);
                lines.add("read " + read.size() + " episode(s) of " + ship);
            } catch (ContactEpisodeCodec.NewerEpisodeSchemaException newer) {
                fenced.add(ship);
                lines.add("left " + file.getFileName() + " as it is (" + newer.getMessage() + "); " + ship
                        + " has no collision episodes this boot");
            } catch (ContactEpisodeCodec.CorruptEpisodeFileException | IOException corrupt) {
                setAside(file, corrupt.getMessage(), lines);
            }
        }
        return new Loaded(episodes, fenced, lines);
    }

    /**
     * Writes one shard, or deletes it when it is empty.
     *
     * @param write the shard
     * @return the bytes written, {@code 0} for a delete
     * @throws IOException when it cannot be written
     */
    public int write(ContactEpisodeBook.ShardWrite write) throws IOException {
        Path file = directory.resolve("ship-" + write.ship().value() + ".episodes");
        if (write.episodes().isEmpty()) {
            Files.deleteIfExists(file);
            return 0;
        }
        if (write.episodes().size() > ContactEpisodeCodec.MAX_EPISODES) {
            throw new IOException("shard of " + write.ship() + " holds " + write.episodes().size() + " episodes, above "
                    + ContactEpisodeCodec.MAX_EPISODES);
        }
        byte[] bytes = ContactEpisodeCodec.encode(write.ship(), write.episodes());
        writeAtomically(file, bytes);
        return bytes.length;
    }

    private static void setAside(Path file, String why, List<String> lines) throws IOException {
        Path aside = file.resolveSibling(file.getFileName() + ".unreadable");
        Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
        lines.add("set aside " + file.getFileName() + " as .unreadable: " + why);
    }

    private static void writeAtomically(Path file, byte[] bytes) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temporary, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        // The rename itself must survive a power loss: force the directory where the platform allows it.
        try (java.nio.channels.FileChannel directory = java.nio.channels.FileChannel.open(file.getParent(),
                StandardOpenOption.READ)) {
            directory.force(true);
        } catch (IOException | UnsupportedOperationException notSupported) {
            // Windows cannot open a directory as a channel; its rename is already durable on NTFS.
        }
    }
}
