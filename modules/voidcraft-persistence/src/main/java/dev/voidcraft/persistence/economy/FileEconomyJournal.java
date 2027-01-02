package dev.voidcraft.persistence.economy;

import dev.voidcraft.domain.economy.EconomyJournal;
import dev.voidcraft.domain.economy.EconomyRecord;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The economy journal as one append-only text file, {@code <world>/voidcraft/economy/journal.log}: a header line,
 * then one {@link EconomyRecordCodec} line per record, each forced to disk before {@link #append} returns.
 *
 * <p>On load, a last line with no newline is the one a crash tore mid-write: it is cut off and logged. Any other bad
 * line, or a header from a newer version, refuses the whole journal and leaves the file byte for byte as found, so an
 * operator can look at it: the economy then stays closed rather than start from a wrong balance.
 *
 * <p>Windows cannot open a directory as a channel, so the directory is forced only where it can be (ADR-0170 A6,
 * the owner's 2026-11-29 rule); NTFS journals the file's creation itself.
 */
public final class FileEconomyJournal implements EconomyJournal {

    /** The journal format this build writes and reads. */
    public static final int VERSION = 1;

    private static final String HEADER = "voidcraft-economy ";

    private final Path file;
    private final Directories directories;
    private FileChannel channel;
    private int tornBytes;

    /** How a directory is forced, injectable so the Windows path can be tested on Linux. */
    public static class Directories {
        private final boolean forceable;

        /** @param forceable whether this platform can force a directory */
        public Directories(boolean forceable) {
            this.forceable = forceable;
        }

        /** @return whether an OS of this name can force a directory (every one but Windows) */
        public static boolean forceable(String osName) {
            return !osName.toLowerCase(Locale.ROOT).startsWith("windows");
        }

        void force(Path folder) throws IOException {
            if (!forceable) {
                return;
            }
            try (FileChannel dir = open(folder)) {
                dir.force(true);
            }
        }

        FileChannel open(Path folder) throws IOException {
            return FileChannel.open(folder, StandardOpenOption.READ);
        }
    }

    private FileEconomyJournal(Path file, Directories directories) {
        this.file = file.toAbsolutePath().normalize();
        this.directories = Objects.requireNonNull(directories, "directories");
    }

    /**
     * @param file the journal file; created by {@link #load} when absent
     * @return the journal, not yet loaded
     */
    public static FileEconomyJournal open(Path file) {
        return open(file, new Directories(Directories.forceable(System.getProperty("os.name", ""))));
    }

    static FileEconomyJournal open(Path file, Directories directories) {
        return new FileEconomyJournal(file, directories);
    }

    /** @return how many bytes of a torn last line the last {@link #load} cut off, for the caller to log */
    public int tornBytes() {
        return tornBytes;
    }

    /** @return the file */
    public Path file() {
        return file;
    }

    @Override
    public synchronized List<EconomyRecord> load() throws IOException {
        if (channel != null) {
            throw new IOException("the economy journal is already loaded");
        }
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            create();
            channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
            return List.of();
        }
        byte[] bytes = Files.readAllBytes(file);
        String text = new String(bytes, StandardCharsets.UTF_8);
        int end = text.lastIndexOf('\n') + 1;
        String whole = text.substring(0, end);
        String torn = text.substring(end);
        String[] lines = whole.isEmpty() ? new String[0] : whole.split("\n", -1);
        if (lines.length == 0 || !lines[0].startsWith(HEADER)) {
            throw new IOException("the economy journal " + file + " has no header; it was left as found");
        }
        int version;
        try {
            version = Integer.parseInt(lines[0].substring(HEADER.length()).trim());
        } catch (NumberFormatException bad) {
            throw new IOException("the economy journal " + file + " has a bad header", bad);
        }
        if (version != VERSION) {
            throw new IOException("the economy journal " + file + " is version " + version + "; this build reads "
                    + VERSION + ". It was left as found");
        }
        List<EconomyRecord> records = new ArrayList<>();
        for (int i = 1; i < lines.length - 1; i++) {
            try {
                records.add(EconomyRecordCodec.decode(lines[i]));
            } catch (RuntimeException bad) {
                throw new IOException("the economy journal " + file + " is damaged at line " + (i + 1) + " ("
                        + bad.getMessage() + "); it was left as found", bad);
            }
        }
        channel = FileChannel.open(file, StandardOpenOption.WRITE);
        if (!torn.isEmpty()) {
            tornBytes = torn.getBytes(StandardCharsets.UTF_8).length;
            channel.truncate(whole.getBytes(StandardCharsets.UTF_8).length);
            channel.force(true);
        }
        channel.position(channel.size());
        return records;
    }

    private void create() throws IOException {
        Path parent = file.getParent();
        if (!Files.isDirectory(parent)) {
            Files.createDirectories(parent);
            directories.force(parent.getParent());
        }
        Path staging = file.resolveSibling(file.getFileName() + ".new");
        try (FileChannel created = FileChannel.open(staging, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            write(created, HEADER + VERSION + "\n");
            created.force(true);
        }
        dev.voidcraft.persistence.io.FileReplace.atomically(staging, file);
        directories.force(parent);
    }

    @Override
    public synchronized void append(EconomyRecord record) throws IOException {
        if (channel == null) {
            throw new IOException("the economy journal is not loaded; nothing may be written to it");
        }
        write(channel, EconomyRecordCodec.encode(record) + "\n");
        channel.force(false);
    }

    private static void write(FileChannel channel, String text) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (channel != null) {
            channel.close();
            channel = null;
        }
    }
}
