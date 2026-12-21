package dev.voidcraft.persistence.collision;

import dev.voidcraft.persistence.io.FileReplace;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Worker storage for one sealed geometry image per episode in a server-owned directory.
 * The caller supplies the stream codec, validated identity and survey capacity. No
 * world edit or receipt acknowledgement is implied by a successful file write.
 */
public final class FileContactGeometry {
    private final Path directory;

    private FileContactGeometry(Path directory) {
        this.directory = directory;
    }

    public static FileContactGeometry open(Path directory) throws IOException {
        return new FileContactGeometry(Files.createDirectories(directory));
    }

    @FunctionalInterface
    public interface Writer {
        void write(OutputStream target) throws IOException;
    }

    @FunctionalInterface
    public interface Reader<T> {
        T read(InputStream source) throws IOException;
    }

    private Path path(long generation, long ordinal) {
        if (generation <= 0 || ordinal <= 0) throw new IllegalArgumentException("invalid episode");
        return directory.resolve("pair-" + generation + "-" + ordinal + ".vcp");
    }

    public <T> T read(long generation, long ordinal, Reader<T> reader) throws IOException {
        var file = path(generation, ordinal);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("missing geometry");
        try (var in = new BufferedInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            return reader.read(in);
        }
    }

    public void write(long generation, long ordinal, Writer writer) throws IOException {
        var file = path(generation, ordinal);
        var temp = Files.createTempFile(directory, "geometry-", ".tmp");
        try {
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                    var out = new BufferedOutputStream(Channels.newOutputStream(channel))) {
                writer.write(out);
                out.flush();
                if (channel.size() == 0) throw new IOException("empty geometry");
                channel.force(true);
            }
            publish(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // Share the publication fence across reopenings. Encoding and file sync run outside it.
    private static synchronized void publish(Path temp, Path file) throws IOException {
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.mismatch(temp, file) != -1)
                throw new IOException("conflicting terminal geometry");
            return;
        }
        FileReplace.atomically(temp, file);
        try (var directory = FileChannel.open(file.getParent(), StandardOpenOption.READ)) {
            directory.force(true);
        } catch (IOException | UnsupportedOperationException unsupported) {
            // As with the slice journal, some filesystems cannot open directory channels.
        }
    }
}
