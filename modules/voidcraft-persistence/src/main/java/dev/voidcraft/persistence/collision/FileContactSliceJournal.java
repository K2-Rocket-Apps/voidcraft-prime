package dev.voidcraft.persistence.collision;

import dev.voidcraft.domain.collision.ContactSliceJournal;
import dev.voidcraft.domain.collision.ContactSliceJournal.Entry;
import dev.voidcraft.domain.collision.ContactSliceJournal.Key;
import dev.voidcraft.domain.collision.ContactSliceJournal.Share;
import dev.voidcraft.domain.collision.ContactSliceJournal.Stage;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.FileReplace;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeRecord;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Issue #668 (C1): the collision slice journal on disk, {@code <world>/voidcraft/collision/slices/}.
 *
 * <p>One small text file per slice in flight, {@code slice-<generation>-<ordinal>-<n>.journal}, written to a temporary
 * file with {@code SYNC} and moved into place atomically (the directory forced where the platform allows it; Windows
 * cannot open a directory as a channel and its rename is already durable, as every other store here tolerates). A file
 * is deleted once the book's saved ledger holds its slice's settlement.
 *
 * <p>Reading never repairs. A file that is corrupt, truncated, oversized, from a newer version or misnamed is renamed
 * {@code .unreadable} and skipped, blocking no other slice; when its name still says which episode it belonged to,
 * that episode is reported so the probe refuses its reserved slices rather than re-running them.
 */
public final class FileContactSliceJournal implements ContactSliceJournal {

    /** The format's version; a newer one is set aside, never guessed at. */
    public static final int VERSION = 3;
    /** Bound the encoded episode, two full queues, receipt and checksum before reading. */
    public static final int MAX_BYTES = 640 * 1024;

    private static final Pattern NAME = Pattern.compile("slice-(\\d+)-(\\d+)-(\\d+)\\.journal");
    private static final String HEADER = "voidcraft-collision-slice";

    /** How the directory is forced after a rename; a test injects Windows' refusal. */
    @FunctionalInterface
    interface DirectoryForce {
        void force(Path directory) throws IOException;
    }

    static final DirectoryForce PLATFORM = directory -> {
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(directory,
                StandardOpenOption.READ)) {
            channel.force(true);
        }
    };

    private final Path directory;
    private final DirectoryForce directoryForce;
    private long bytesWritten;
    private long writes;

    private FileContactSliceJournal(Path directory, DirectoryForce directoryForce) {
        this.directory = directory;
        this.directoryForce = directoryForce;
    }

    /** What a boot read. */
    public record Loaded(List<Entry> entries, List<long[]> unreadableEpisodes, List<String> lines) {
        public Loaded {
            entries = List.copyOf(entries);
            unreadableEpisodes = List.copyOf(unreadableEpisodes);
            lines = List.copyOf(lines);
        }
    }

    /**
     * @param directory {@code <world>/voidcraft/collision/slices}
     * @return the journal
     * @throws IOException when the directory cannot be made
     */
    public static FileContactSliceJournal open(Path directory) throws IOException {
        return open(directory, PLATFORM);
    }

    static FileContactSliceJournal open(Path directory, DirectoryForce force) throws IOException {
        Objects.requireNonNull(directory, "directory");
        Files.createDirectories(directory);
        return new FileContactSliceJournal(directory, Objects.requireNonNull(force, "force"));
    }

    /** @return the directory */
    public Path directory() {
        return directory;
    }

    /** @return bytes written so far, for the journal-cost line */
    public long bytesWritten() {
        return bytesWritten;
    }

    /** @return files written so far */
    public long writes() {
        return writes;
    }

    /**
     * Reads every slice file.
     *
     * @return the entries, the episodes whose journal could not be read, and what was found
     * @throws IOException when the directory cannot be listed
     */
    public Loaded load() throws IOException {
        List<Entry> entries = new ArrayList<>();
        List<long[]> unreadable = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> listing = Files.newDirectoryStream(directory, "slice-*.journal")) {
            listing.forEach(files::add);
        }
        files.sort(null);
        for (Path file : files) {
            Matcher name = NAME.matcher(file.getFileName().toString());
            Key key = null;
            try {
                if (name.matches()) {
                    key = new Key(Long.parseLong(name.group(1)), Long.parseLong(name.group(2)),
                            Long.parseLong(name.group(3)));
                }
            } catch (RuntimeException misnamed) {
                key = null;
            }
            if (key == null) {
                setAside(file, "misnamed", lines);
                continue;
            }
            try {
                if (Files.size(file) > MAX_BYTES) {
                    throw new IOException("larger than " + MAX_BYTES + " bytes");
                }
                Entry entry = decode(Files.readString(file, StandardCharsets.UTF_8));
                if (!entry.key().equals(key)) {
                    throw new IOException("names " + entry.key().text() + " but holds another slice");
                }
                entries.add(entry);
            } catch (IOException | RuntimeException corrupt) {
                unreadable.add(new long[] {key.generation(), key.ordinal()});
                setAside(file, String.valueOf(corrupt.getMessage()), lines);
            }
        }
        lines.add(0, "slice journal: " + entries.size() + " slice(s) in flight, " + unreadable.size()
                + " unreadable");
        return new Loaded(entries, unreadable, lines);
    }

    @Override
    public void write(Entry entry) throws IOException {
        byte[] bytes = encode(entry).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("slice entry of " + bytes.length + " bytes");
        }
        writeAtomically(file(entry.key()), bytes);
        bytesWritten += bytes.length;
        writes++;
    }

    @Override
    public void remove(Key key) throws IOException {
        Files.deleteIfExists(file(key));
    }

    private Path file(Key key) {
        return directory.resolve("slice-" + key.generation() + "-" + key.ordinal() + "-" + key.slice() + ".journal");
    }

    /**
     * @param entry an entry
     * @return its text form
     */
    public static String encode(Entry entry) {
        StringBuilder text = new StringBuilder();
        text.append(HEADER).append(' ').append(VERSION).append('\n');
        Key key = entry.key();
        text.append("slice ").append(key.generation()).append(' ').append(key.ordinal()).append(' ')
                .append(key.slice()).append('\n');
        text.append("world ").append(entry.worldShare()).append(' ').append(entry.worldStage()).append(' ')
                .append(entry.worldConsumed()).append('\n');
        text.append("settled ").append(entry.ackVersion()).append(' ').append(entry.settledTick()).append('\n');
        share(text, "a", entry.a());
        entry.b().ifPresent(b -> share(text, "b", b));
        entry.checkpoint().ifPresent(record -> {
            byte[] bytes = ContactEpisodeCodec.encode(record.id().a(), List.of(record));
            text.append("episode ").append(java.util.Base64.getEncoder().encodeToString(bytes)).append('\n');
        });
        text.append("end\n");
        return text.toString();
    }

    private static void share(StringBuilder text, String side, Share share) {
        text.append(side).append(' ').append(share.ship().value()).append(' ').append(share.reserved()).append(' ')
                .append(share.stage().name()).append(' ').append(share.consumed()).append(' ').append(share.eu())
                .append(' ').append(share.calibration()).append('\n');
    }

    /**
     * @param text a file's text
     * @return its entry
     * @throws IOException when it is not exactly one entry of this version
     */
    public static Entry decode(String text) throws IOException {
        String[] lines = text.split("\n", -1);
        try {
            int at = 0;
            String[] header = fields(lines[at++], HEADER, 2);
            int version = Integer.parseInt(header[1]);
            if (version > VERSION || version < 1) {
                throw new IOException("journal version " + version + ", this build reads " + VERSION);
            }
            String[] slice = fields(lines[at++], "slice", 4);
            Key key = new Key(Long.parseLong(slice[1]), Long.parseLong(slice[2]), Long.parseLong(slice[3]));
            String[] terrain = fields(lines[at++], "world", version >= 3 ? 4 : 2);
            long world = Long.parseLong(terrain[1]);
            String[] settled = fields(lines[at++], "settled", 3);
            Share a = share(fields(lines[at++], "a", 7));
            Optional<Share> b = Optional.empty();
            if (lines[at].startsWith("b ")) {
                b = Optional.of(share(fields(lines[at++], "b", 7)));
            }
            Optional<EpisodeRecord> checkpoint = Optional.empty();
            if (version >= 2 && lines[at].startsWith("episode ")) {
                var bytes = java.util.Base64.getDecoder().decode(fields(lines[at++], "episode", 2)[1]);
                try {
                    var records = ContactEpisodeCodec.decode(a.ship(), bytes);
                    if (records.size() != 1) { throw new IOException("invalid checkpoint count"); }
                    checkpoint = Optional.of(records.get(0));
                } catch (ContactEpisodeCodec.CorruptEpisodeFileException
                        | ContactEpisodeCodec.NewerEpisodeSchemaException invalid) {
                    throw new IOException("invalid episode checkpoint", invalid);
                }
            }
            fields(lines[at++], "end", 1);
            if (at != lines.length - 1 || !lines[at].isEmpty()) {
                throw new IOException("trailing text after end");
            }
            return new Entry(key, a, b, world, Long.parseLong(settled[1]), Long.parseLong(settled[2]),
                    checkpoint, version >= 3 ? Stage.valueOf(terrain[2]) : Stage.RESERVED,
                    version >= 3 ? Long.parseLong(terrain[3]) : 0);
        } catch (ArrayIndexOutOfBoundsException truncated) {
            throw new IOException("truncated", truncated);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("malformed: " + malformed.getMessage(), malformed);
        }
    }

    private static Share share(String[] fields) {
        return new Share(new ShipKey(Long.parseLong(fields[1])), Long.parseLong(fields[2]), Stage.valueOf(fields[3]),
                Long.parseLong(fields[4]), Long.parseLong(fields[5]), Integer.parseInt(fields[6]));
    }

    private static String[] fields(String line, String tag, int count) throws IOException {
        String[] fields = line.split(" ", -1);
        if (fields.length != count || !fields[0].equals(tag)) {
            throw new IOException("expected '" + tag + "' with " + (count - 1) + " field(s)");
        }
        return fields;
    }

    private static void setAside(Path file, String why, List<String> lines) throws IOException {
        Path aside = file.resolveSibling(file.getFileName() + ".unreadable");
        FileReplace.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
        lines.add("set aside " + file.getFileName() + " as .unreadable: " + why);
    }

    private void writeAtomically(Path file, byte[] bytes) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        // SYNC on a stream forces every intermediate 8 KiB chunk. The receipt becomes visible only
        // at rename, so force the complete temporary file (including metadata) once before that.
        try (var channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            var buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        FileReplace.atomically(temporary, file);
        try {
            directoryForce.force(file.getParent());
        } catch (IOException | UnsupportedOperationException notSupported) {
            // Windows cannot open a directory as a channel (AccessDeniedException); its rename is already durable.
        }
    }
}
