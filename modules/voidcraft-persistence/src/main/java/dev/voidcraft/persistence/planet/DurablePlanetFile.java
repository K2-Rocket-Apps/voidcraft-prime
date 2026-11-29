package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared strict file boundary for bindings and the journal. Never suppress an unavailable directory force on a platform
 * that has one. Windows has none: Java cannot open a directory as a channel there, and NTFS journals the rename itself
 * (ADR-0170 A6). Treating that as a failure left Earth unbound in every Windows world, so no crossing was ever
 * admitted.
 */
final class DurablePlanetFile {
    private final Path file;
    private final NioOperations operations;

    DurablePlanetFile(Path file, NioOperations operations) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    Optional<Bytes> read(int limit) throws IOException {
        return operations.read(file, limit);
    }

    void compareAndWrite(Optional<Bytes> expected, Bytes bytes, int limit) throws IOException {
        Path parent = file.getParent();
        List<Path> missing = new ArrayList<>();
        Path current = parent;
        // No exists() shortcut: an unreadable parent is not an absent parent.
        while (true) {
            try {
                BasicFileAttributes attrs = Files.readAttributes(current, BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isDirectory()) { throw new IOException("planet parent is not a directory: " + current); }
                break;
            } catch (NoSuchFileException absent) {
                missing.add(current);
                current = current.getParent();
                if (current == null || missing.size() > 8) {
                    throw new IOException("planet storage has no nearby existing parent", absent);
                }
            }
        }
        for (int i = missing.size() - 1; i >= 0; i--) {
            Path created = missing.get(i);
            Files.createDirectory(created);
            operations.syncDirectory(created.getParent());
        }
        Path lockPath = file.resolveSibling(file.getFileName() + ".lock");
        try (FileChannel lockChannel = FileChannel.open(lockPath, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                FileLock lock = lockChannel.tryLock()) {
            if (lock == null) { throw new IOException("another planet writer still owns this file"); }
            if (!operations.read(file, limit).equals(expected)) {
                throw new IOException("planet file changed after this writer read its predecessor");
            }
            Path temp = file.resolveSibling(file.getFileName() + ".pending");
            operations.forceWrite(temp, bytes);
            operations.atomicReplace(temp, file);
            operations.syncDirectory(parent);
        } catch (OverlappingFileLockException busy) {
            throw new IOException("another planet writer still owns this file", busy);
        }
    }

    /** Injectable failure points, not alternative durability policy. Production uses these exact NIO operations. */
    static class NioOperations {
        private final boolean directoryForce;

        NioOperations() {
            this(directoryForceAvailable(System.getProperty("os.name", "")));
        }

        /** @param directoryForce whether this platform can force a directory; when not, the rename is durable alone */
        NioOperations(boolean directoryForce) {
            this.directoryForce = directoryForce;
        }

        /** Windows cannot open a directory as a channel; every other platform the game runs on can, and must. */
        static boolean directoryForceAvailable(String osName) {
            return !osName.toLowerCase(java.util.Locale.ROOT).startsWith("windows");
        }

        public Optional<Bytes> read(Path file, int limit) throws IOException {
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException absent) {
                return Optional.empty();
            }
            if (!attrs.isRegularFile() || attrs.size() > limit) {
                throw new IOException("planet file is not a bounded regular file: " + file);
            }
            try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = in.readNBytes(limit + 1);
                if (bytes.length > limit) { throw new IOException("planet file grew beyond its size bound"); }
                return Optional.of(new Bytes(bytes));
            }
        }

        public void forceWrite(Path file, Bytes bytes) throws IOException {
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes.copy());
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
        }

        public void atomicReplace(Path source, Path destination) throws IOException {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }

        public void syncDirectory(Path directory) throws IOException {
            if (!directoryForce) { return; }
            try (FileChannel channel = openDirectory(directory)) {
                channel.force(true);
            }
        }

        FileChannel openDirectory(Path directory) throws IOException {
            return FileChannel.open(directory, StandardOpenOption.READ);
        }
    }
}
