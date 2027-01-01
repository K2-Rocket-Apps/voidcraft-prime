package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One instance per locked world. Writes are serialized on its package writer, outside the server tick. */
public final class FileShipPackages {

    @FunctionalInterface
    interface Replace {
        void atomically(Path source, Path target) throws IOException;
    }

    private final Path root;
    private final Replace replace;

    public FileShipPackages(Path world) {
        this(world, FileReplace::atomically);
    }

    FileShipPackages(Path world, Replace replace) {
        root = world.toAbsolutePath().normalize().resolve("voidcraft/engine");
        this.replace = replace;
    }

    private Path ships() {
        return root.resolve("ships");
    }

    private Path directory(ShipHeader header) {
        if (header.arriving()) {
            return root.resolve("arriving").resolve(header.transfer().orElseThrow().id().toString());
        }
        return ships();
    }

    private static Path file(Path directory, ShipId id) {
        return directory.resolve(id + ".vship");
    }

    private static InputStream open(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("ship package is not a regular file " + file);
        }
        return Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
    }

    private static ShipHeader checkPath(Path file, ShipHeader header, boolean arriving) throws IOException {
        if (!file.equals(file(file.getParent(), header.id())) || header.arriving() != arriving) {
            throw new IOException("misplaced ship package " + file);
        }
        return header;
    }

    /** Only live ship headers, in stable file order. Transfers and unfinished writes are never traversed. */
    public List<ShipHeader> headers() throws IOException {
        Path directory = ships();
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        checkDirectory(directory);
        var result = new ArrayList<ShipHeader>();
        try (var paths = Files.list(directory)) {
            for (var path : paths.filter(p -> p.getFileName().toString().endsWith(".vship")).sorted().toList()) {
                try (var in = open(path)) {
                    result.add(checkPath(path, ShipPackageCodec.header(in), false));
                }
            }
        }
        return List.copyOf(result);
    }

    public ShipPackage load(ShipId id) throws IOException {
        checkDirectory(ships());
        return read(file(ships(), id), false);
    }

    private static ShipPackage read(Path file, boolean arriving) throws IOException {
        try (var in = open(file)) {
            var ship = ShipPackageCodec.read(in);
            checkPath(file, ship.header(), arriving);
            return ship;
        }
    }

    /** Force each complete file before replacement and force each changed directory once per batch. */
    public synchronized void save(List<ShipPackage> batch) throws IOException {
        var failures = writeBatch(batch);
        if (!failures.isEmpty()) {
            throw failures.values().iterator().next();
        }
    }

    /** A sharing violation on one file must not prevent progress on the rest of the batch. */
    synchronized Map<ShipHeader, IOException> writeBatch(List<ShipPackage> batch) {
        var targets = new HashSet<Path>();
        for (var ship : batch) {
            var header = ship.header();
            if (!targets.add(file(directory(header), header.id()))) {
                throw new IllegalArgumentException("two writes for one ship in the same batch");
            }
        }
        var failed = new LinkedHashMap<ShipHeader, IOException>();
        var changed = new LinkedHashMap<Path, List<ShipHeader>>();
        for (var ship : batch) {
            var directory = directory(ship.header());
            try {
                saveOne(directory, ship);
                changed.computeIfAbsent(directory, ignored -> new ArrayList<>()).add(ship.header());
            } catch (IOException failure) {
                failed.put(ship.header(), failure);
            }
        }
        for (var entry : changed.entrySet()) {
            try {
                forceDirectory(entry.getKey());
            } catch (IOException failure) {
                entry.getValue().forEach(header -> failed.put(header, failure));
            }
        }
        return failed;
    }

    private static ShipPackage checked(Path path) throws IOException {
        try (var in = open(path)) {
            return ShipPackageCodec.read(in);
        }
    }

    private boolean alreadySaved(ShipPackage previous, ShipPackage ship) throws IOException {
        var old = previous.header();
        var header = ship.header();
        if (!directory(old).equals(directory(header)) || !header.id().equals(old.id())
                || !old.key().equals(header.key()) || header.number() != old.number()
                || header.owner() < old.owner() || header.save() < old.save()) {
            throw new IOException("stale or conflicting ship owner or save for " + header.id());
        }
        if (old.save() != header.save() || old.owner() != header.owner()) {
            return false;
        }
        if (!previous.equals(ship)) {
            throw new IOException("conflicting ship contents at save " + header.save());
        }
        return true;
    }

    private static void forceFile(Path file) throws IOException {
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            channel.force(true);
        }
    }

    private void saveOne(Path directory, ShipPackage ship) throws IOException {
        var header = ship.header();
        createDirectory(directory);
        Path target = file(directory, header.id());
        // A damaged or unsupported existing package must not be covered up by a good replacement.
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS) && alreadySaved(checked(target), ship)) {
            return; // A retry still forces the directory.
        }
        Path staging = directory.resolve(header.id() + ".vship.tmp");
        if (Files.notExists(staging, LinkOption.NOFOLLOW_LINKS)) {
            writeNew(staging, ship);
        } else {
            // A blocked replacement may have left either or both of these files. Validate the entire
            // sequence before moving anything. The live index never treats either as a committed ship.
            var pending = checked(staging);
            Path next = staging.resolveSibling(staging.getFileName() + ".new");
            if (!Files.notExists(next, LinkOption.NOFOLLOW_LINKS)) {
                var replacement = checked(next);
                alreadySaved(pending, replacement);
                alreadySaved(replacement, ship);
                forceFile(next);
                replace.atomically(next, staging);
                pending = replacement;
            }
            if (alreadySaved(pending, ship)) {
                forceFile(staging);
            } else {
                writeNew(next, ship);
                replace.atomically(next, staging);
            }
        }
        replace.atomically(staging, target);
    }

    private static void writeNew(Path staging, ShipPackage ship) throws IOException {
        var channel = FileChannel.open(staging, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW);
        try (channel) {
            var out = new BufferedOutputStream(Channels.newOutputStream(channel));
            ShipPackageCodec.write(out, ship);
            out.flush();
            channel.force(true);
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(staging);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** An unplaceable hull stays recoverable with its reason, outside the live index. */
    public synchronized void aside(ShipId id, String reason) throws IOException {
        if (reason.isBlank()) {
            throw new IllegalArgumentException("a ship set aside needs a reason");
        }
        checkDirectory(ships());
        var source = file(ships(), id);
        try (var in = open(source)) {
            checkPath(source, ShipPackageCodec.header(in), false);
        }
        Path aside = root.resolve("aside");
        createDirectory(aside);
        if (!Files.notExists(file(aside, id), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("a package is already set aside for " + id);
        }
        Path note = aside.resolve(id + ".txt");
        if (Files.notExists(note, LinkOption.NOFOLLOW_LINKS)) {
            try (var channel = FileChannel.open(note, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW)) {
                var bytes = StandardCharsets.UTF_8.encode(reason);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
        } else {
            byte[] bytes = reason.getBytes(StandardCharsets.UTF_8);
            try (var in = open(note)) {
                if (!java.util.Arrays.equals(bytes, in.readNBytes(bytes.length + 1))) {
                    throw new IOException("conflicting reason for setting aside " + id);
                }
            }
            forceFile(note);
        }
        forceDirectory(aside);
        FileReplace.move(source, file(aside, id));
        forceDirectory(aside);
        forceDirectory(ships());
    }

    private void checkDirectory(Path directory) throws IOException {
        for (var part = directory; !part.equals(root.getParent().getParent()); part = part.getParent()) {
            if (!Files.isDirectory(part, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("invalid ship directory " + part);
            }
        }
    }

    private void createDirectory(Path directory) throws IOException {
        var path = root.getParent().getParent();
        for (var name : path.relativize(directory)) {
            path = path.resolve(name);
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(path);
                forceDirectory(path.getParent());
            }
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("invalid ship directory " + path);
            }
        }
    }

    private static void forceDirectory(Path path) throws IOException {
        if (!FileReplace.retriesOnThisPlatform()) {
            try (var channel = FileChannel.open(path, StandardOpenOption.READ)) {
                channel.force(true);
            }
        }
    }
}
