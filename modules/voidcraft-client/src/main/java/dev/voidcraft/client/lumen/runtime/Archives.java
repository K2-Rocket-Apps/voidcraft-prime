package dev.voidcraft.client.lumen.runtime;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Unpacks the runtime archives the catalog downloads (ADR-0136 D10): llama.cpp's {@code .tar.gz} and {@code .zip}
 * releases and sherpa-onnx's wheels, which are zips. The JDK reads zips but has no tar reader, so this class carries a
 * small one over {@link GZIPInputStream}, covering the POSIX ustar, GNU and pax headers those releases use.
 *
 * <p>An archive is untrusted until proven otherwise, even one whose hash matched, so every entry is checked before it
 * touches the disk: an absolute name, a drive letter, a {@code ..} segment, an absolute link or a link whose target
 * leaves the extraction directory is refused, and every file is written only after its parent's real path has been
 * confirmed to lie inside the directory. Devices and FIFOs are refused. A hard link is written as a copy of a file the
 * archive already extracted. Entry counts and sizes are bounded by {@link Limits}, counted from the bytes actually
 * written rather than from the headers.
 *
 * <p>On a POSIX file system each file keeps its owner, group and other read and execute bits (llama-server and the
 * sherpa-onnx programs must stay executable), the owner can always read and write it, and nothing is ever made
 * set-user-id, set-group-id or writable by others.
 */
public final class Archives {

    /**
     * What one extraction may write.
     *
     * @param maxEntries the most entries
     * @param maxTotalBytes the most bytes in all files together
     * @param maxEntryBytes the most bytes in one file
     */
    public record Limits(int maxEntries, long maxTotalBytes, long maxEntryBytes) {

        /** Generous for any runtime release: the largest, llama.cpp's Vulkan build, is about 55 files and 150 MB. */
        public static final Limits DEFAULT = new Limits(20_000, 4L << 30, 2L << 30);

        public Limits {
            if (maxEntries <= 0 || maxTotalBytes <= 0 || maxEntryBytes <= 0) {
                throw new IllegalArgumentException("every archive limit must be positive");
            }
        }
    }

    /**
     * What an extraction wrote.
     *
     * @param root the directory it wrote into
     * @param files regular files written (hard links included)
     * @param directories directories made
     * @param links symbolic links made
     * @param bytes bytes written to files
     */
    public record Extraction(Path root, int files, int directories, int links, long bytes) {
    }

    /** An archive refused because an entry would reach outside its directory, or is not a kind we write. */
    public static final class UnsafeArchiveException extends IOException {

        private static final long serialVersionUID = 1L;

        UnsafeArchiveException(String message) {
            super(message);
        }
    }

    private static final int S_IFMT = 0170000;
    private static final int S_IFLNK = 0120000;
    private static final int S_IFDIR = 0040000;
    private static final int UNIX_HOST = 3;
    private static final long MAX_HEADER_BYTES = 1L << 20;

    private Archives() {
    }

    /**
     * Unpacks a zip (or wheel) or a gzip-compressed tar into a directory, telling them apart by their first bytes.
     *
     * @param archive the archive
     * @param target the directory to write into; made if missing, and may already hold another archive's files
     * @return what was written
     * @throws IOException when the archive is unreadable or unsafe
     */
    public static Extraction extract(Path archive, Path target) throws IOException {
        return extract(archive, target, Limits.DEFAULT);
    }

    /**
     * Unpacks an archive within limits.
     *
     * @param archive the archive
     * @param target the directory to write into
     * @param limits what it may write
     * @return what was written
     * @throws IOException when the archive is unreadable, unsafe or over a limit
     */
    public static Extraction extract(Path archive, Path target, Limits limits) throws IOException {
        byte[] magic = new byte[4];
        int read;
        try (InputStream in = Files.newInputStream(archive)) {
            read = in.readNBytes(magic, 0, magic.length);
        }
        if (read >= 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4) {
            return extractZip(archive, target, limits);
        }
        if (read >= 2 && (magic[0] & 0xff) == 0x1f && (magic[1] & 0xff) == 0x8b) {
            return extractTarGz(archive, target, limits);
        }
        throw new IOException(archive.getFileName() + " is neither a zip nor a gzip-compressed tar");
    }

    // ------------------------------------------------------------------------------------------------------------
    // zip
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Unpacks a zip. The JDK's {@link ZipFile} inflates the entries; the Unix modes it does not expose (the executable
     * bit, and whether an entry is a symbolic link) are read from the central directory here.
     *
     * @param archive the zip
     * @param target the directory to write into
     * @param limits what it may write
     * @return what was written
     * @throws IOException when the zip is unreadable, unsafe or over a limit
     */
    public static Extraction extractZip(Path archive, Path target, Limits limits) throws IOException {
        Writer writer = new Writer(target, limits);
        Map<String, Integer> modes = unixModes(archive);
        try (ZipFile zip = new ZipFile(archive.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                writer.count();
                Integer mode = modes.get(entry.getName());
                int type = mode == null ? 0 : mode & S_IFMT;
                if (entry.isDirectory() || type == S_IFDIR) {
                    writer.directory(entry.getName());
                } else if (type == S_IFLNK) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        byte[] link = in.readNBytes(4_097);
                        if (link.length > 4_096) {
                            throw new UnsafeArchiveException(entry.getName() + ": link target too long");
                        }
                        writer.symlink(entry.getName(), new String(link, StandardCharsets.UTF_8));
                    }
                } else if (type == 0 || type == 0100000) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        writer.file(entry.getName(), in, mode == null ? -1 : mode & 07777);
                    }
                } else {
                    throw new UnsafeArchiveException(entry.getName() + ": not a file, directory or link");
                }
            }
        }
        return writer.finish();
    }

    /**
     * Reads each entry's Unix mode from a zip's central directory, which {@link ZipEntry} keeps to itself. An entry
     * written by a non-Unix tool has no mode and is absent from the map.
     *
     * @param archive the zip
     * @return the modes by entry name
     * @throws IOException when the zip cannot be read
     */
    static Map<String, Integer> unixModes(Path archive) throws IOException {
        Map<String, Integer> modes = new HashMap<>();
        try (SeekableByteChannel channel = Files.newByteChannel(archive, StandardOpenOption.READ)) {
            long size = channel.size();
            int tailLength = (int) Math.min(size, 22 + 65_535);
            ByteBuffer tail = readAt(channel, size - tailLength, tailLength);
            int eocd = -1;
            for (int i = tailLength - 22; i >= 0; i--) {
                if (tail.getInt(i) == 0x06054b50) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) {
                throw new IOException(archive.getFileName() + " has no zip central directory");
            }
            long entries = tail.getShort(eocd + 10) & 0xffffL;
            long directorySize = tail.getInt(eocd + 12) & 0xffffffffL;
            long directoryOffset = tail.getInt(eocd + 16) & 0xffffffffL;
            if (entries == 0xffffL || directorySize == 0xffffffffL || directoryOffset == 0xffffffffL) {
                long locator = size - tailLength + eocd - 20;
                ByteBuffer zip64Locator = locator >= 0 ? readAt(channel, locator, 20) : null;
                if (zip64Locator == null || zip64Locator.getInt(0) != 0x07064b50) {
                    throw new IOException(archive.getFileName() + " has a malformed zip64 directory");
                }
                ByteBuffer zip64 = readAt(channel, zip64Locator.getLong(8), 56);
                if (zip64.getInt(0) != 0x06064b50) {
                    throw new IOException(archive.getFileName() + " has a malformed zip64 directory");
                }
                directorySize = zip64.getLong(40);
                directoryOffset = zip64.getLong(48);
            }
            if (directorySize > 64L << 20 || directoryOffset + directorySize > size) {
                throw new IOException(archive.getFileName() + " has an implausible zip central directory");
            }
            ByteBuffer directory = readAt(channel, directoryOffset, (int) directorySize);
            int at = 0;
            while (at + 46 <= directorySize && directory.getInt(at) == 0x02014b50) {
                int madeBy = directory.getShort(at + 4) & 0xffff;
                int nameLength = directory.getShort(at + 28) & 0xffff;
                int extraLength = directory.getShort(at + 30) & 0xffff;
                int commentLength = directory.getShort(at + 32) & 0xffff;
                long external = directory.getInt(at + 38) & 0xffffffffL;
                if (at + 46 + nameLength > directorySize) {
                    break;
                }
                byte[] name = new byte[nameLength];
                directory.get(at + 46, name);
                if ((madeBy >> 8) == UNIX_HOST && (external >>> 16) != 0) {
                    modes.put(new String(name, StandardCharsets.UTF_8), (int) (external >>> 16));
                }
                at += 46 + nameLength + extraLength + commentLength;
            }
        }
        return modes;
    }

    private static ByteBuffer readAt(SeekableByteChannel channel, long position, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        channel.position(position);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) {
                throw new EOFException("zip ends inside its central directory");
            }
        }
        buffer.flip();
        return buffer;
    }

    // ------------------------------------------------------------------------------------------------------------
    // tar.gz
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Unpacks a gzip-compressed tar: POSIX ustar (with its name prefix), GNU (with its long-name and long-link
     * records and base-256 sizes) and pax (its {@code path}, {@code linkpath} and {@code size} records).
     *
     * @param archive the tarball
     * @param target the directory to write into
     * @param limits what it may write
     * @return what was written
     * @throws IOException when the tarball is unreadable, unsafe or over a limit
     */
    public static Extraction extractTarGz(Path archive, Path target, Limits limits) throws IOException {
        Writer writer = new Writer(target, limits);
        try (InputStream in = new GZIPInputStream(new BufferedInputStream(Files.newInputStream(archive)), 65_536)) {
            byte[] header = new byte[512];
            String longName = null;
            String longLink = null;
            Map<String, String> pax = Map.of();
            while (true) {
                if (!readBlock(in, header)) {
                    break;
                }
                if (allZero(header)) {
                    break;
                }
                checkChecksum(header);
                char type = (char) header[156];
                long size = pax.containsKey("size") ? parseDecimal(pax.get("size")) : size(header);
                if (size < 0) {
                    throw new IOException("a tar entry has a negative size");
                }
                if (type == 'x' || type == 'g' || type == 'L' || type == 'K') {
                    if (size > MAX_HEADER_BYTES) {
                        throw new UnsafeArchiveException("a tar extended header is larger than 1 MiB");
                    }
                    byte[] data = readData(in, size);
                    if (type == 'x') {
                        pax = parsePax(data);
                    } else if (type == 'L') {
                        longName = cString(data, 0, data.length);
                    } else if (type == 'K') {
                        longLink = cString(data, 0, data.length);
                    }
                    // A global pax header ('g') sets defaults for the rest of the archive; none it may set changes
                    // where or what we write, so it is read past.
                    continue;
                }
                String name = pax.getOrDefault("path", longName != null ? longName : headerName(header));
                String link = pax.getOrDefault("linkpath", longLink != null ? longLink : cString(header, 157, 100));
                int mode = (int) parseOctal(header, 100, 8);
                longName = null;
                longLink = null;
                pax = Map.of();
                writer.count();
                switch (type) {
                    case '0', '\0', '7' -> writer.file(name, new Bounded(in, size), mode & 07777);
                    case '5' -> {
                        writer.directory(name);
                        skip(in, size);
                    }
                    case '2' -> {
                        writer.symlink(name, link);
                        skip(in, size);
                    }
                    case '1' -> {
                        writer.hardlink(name, link);
                        skip(in, size);
                    }
                    default -> throw new UnsafeArchiveException(name + ": tar entry type '" + type
                            + "' is not a file, directory or link");
                }
                skipPadding(in, size);
            }
        }
        return writer.finish();
    }

    private static boolean readBlock(InputStream in, byte[] block) throws IOException {
        int read = in.readNBytes(block, 0, block.length);
        if (read == 0) {
            return false;
        }
        if (read < block.length) {
            throw new EOFException("tar ends inside a header");
        }
        return true;
    }

    private static boolean allZero(byte[] block) {
        for (byte b : block) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static void checkChecksum(byte[] header) throws IOException {
        long recorded = parseOctal(header, 148, 8);
        long unsigned = 0;
        for (int i = 0; i < header.length; i++) {
            unsigned += (i >= 148 && i < 156) ? ' ' : (header[i] & 0xff);
        }
        if (recorded != unsigned) {
            throw new IOException("a tar header's checksum does not match");
        }
    }

    private static String headerName(byte[] header) {
        String name = cString(header, 0, 100);
        // Only POSIX ustar ("ustar\0") has a name prefix; GNU tar ("ustar  \0") keeps other fields there.
        boolean posix = header[257] == 'u' && header[258] == 's' && header[259] == 't' && header[260] == 'a'
                && header[261] == 'r' && header[262] == 0;
        if (posix) {
            String prefix = cString(header, 345, 155);
            if (!prefix.isEmpty()) {
                return prefix + "/" + name;
            }
        }
        return name;
    }

    private static long size(byte[] header) throws IOException {
        if ((header[124] & 0x80) != 0) {
            // GNU base-256: the remaining bits of the field, big-endian.
            long value = header[124] & 0x7f;
            for (int i = 125; i < 136; i++) {
                if ((value >>> 55) != 0) {
                    throw new IOException("a tar entry is larger than any file we write");
                }
                value = (value << 8) | (header[i] & 0xff);
            }
            return value;
        }
        return parseOctal(header, 124, 12);
    }

    private static long parseOctal(byte[] header, int offset, int length) throws IOException {
        long value = 0;
        int end = offset + length;
        int i = offset;
        while (i < end && (header[i] == ' ' || header[i] == 0)) {
            i++;
        }
        for (; i < end; i++) {
            byte b = header[i];
            if (b == 0 || b == ' ') {
                break;
            }
            if (b < '0' || b > '7') {
                throw new IOException("a tar header holds a malformed number");
            }
            value = (value << 3) | (b - '0');
        }
        return value;
    }

    private static long parseDecimal(String text) throws IOException {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException malformed) {
            throw new IOException("a pax size is not a number");
        }
    }

    private static String cString(byte[] bytes, int offset, int length) {
        int end = offset;
        while (end < offset + length && bytes[end] != 0) {
            end++;
        }
        return new String(bytes, offset, end - offset, StandardCharsets.UTF_8);
    }

    /** Reads pax records, each {@code "<length> <key>=<value>\n"} with the length counting the whole record. */
    static Map<String, String> parsePax(byte[] data) throws IOException {
        Map<String, String> records = new HashMap<>();
        int at = 0;
        while (at < data.length) {
            int space = at;
            while (space < data.length && data[space] != ' ') {
                space++;
            }
            if (space >= data.length) {
                throw new IOException("a pax record has no length");
            }
            int length;
            try {
                length = Integer.parseInt(new String(data, at, space - at, StandardCharsets.US_ASCII));
            } catch (NumberFormatException malformed) {
                throw new IOException("a pax record's length is not a number");
            }
            if (length <= space - at + 1 || at + length > data.length || data[at + length - 1] != '\n') {
                throw new IOException("a pax record's length is wrong");
            }
            String record = new String(data, space + 1, at + length - space - 2, StandardCharsets.UTF_8);
            int equals = record.indexOf('=');
            if (equals <= 0) {
                throw new IOException("a pax record has no key");
            }
            records.put(record.substring(0, equals), record.substring(equals + 1));
            at += length;
        }
        return records;
    }

    private static byte[] readData(InputStream in, long size) throws IOException {
        byte[] data = in.readNBytes((int) size);
        if (data.length != size) {
            throw new EOFException("tar ends inside an entry");
        }
        skipPadding(in, size);
        return data;
    }

    private static void skip(InputStream in, long size) throws IOException {
        long left = size;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) {
                    throw new EOFException("tar ends inside an entry");
                }
                skipped = 1;
            }
            left -= skipped;
        }
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long padding = (512 - (size % 512)) % 512;
        skip(in, padding);
    }

    /** One tar entry's bytes, and not one more. */
    private static final class Bounded extends InputStream {

        private final InputStream in;
        private long left;

        Bounded(InputStream in, long size) {
            this.in = in;
            this.left = size;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (left <= 0) {
                return -1;
            }
            int read = in.read(buffer, offset, (int) Math.min(length, left));
            if (read < 0) {
                throw new EOFException("tar ends inside an entry");
            }
            left -= read;
            return read;
        }

        @Override
        public void close() throws IOException {
            // Whatever the writer did not read is skipped so the next header lines up.
            Archives.skip(in, left);
            left = 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Writing, with every check
    // ------------------------------------------------------------------------------------------------------------

    /** Writes entries inside one directory and refuses anything that would leave it. */
    private static final class Writer {

        private final Path root;
        private final Path realRoot;
        private final Limits limits;
        private final boolean posix;
        private final List<Path> links = new ArrayList<>();
        private final List<String[]> deferredLinks = new ArrayList<>();
        private int entries;
        private int files;
        private int directories;
        private long bytes;

        Writer(Path target, Limits limits) throws IOException {
            this.root = target.toAbsolutePath().normalize();
            this.limits = Objects.requireNonNull(limits, "limits");
            Files.createDirectories(root);
            this.realRoot = root.toRealPath();
            this.posix = Files.getFileAttributeView(root, PosixFileAttributeView.class) != null;
        }

        void count() throws UnsafeArchiveException {
            if (++entries > limits.maxEntries()) {
                throw new UnsafeArchiveException("the archive has more than " + limits.maxEntries() + " entries");
            }
        }

        /**
         * @param name an entry's name
         * @return where it goes, or empty for the root itself
         */
        private Optional<Path> resolve(String name) throws UnsafeArchiveException {
            if (name.isEmpty() || name.indexOf('\0') >= 0) {
                throw new UnsafeArchiveException("an entry has an empty or malformed name");
            }
            String path = name.replace('\\', '/');
            if (path.startsWith("/") || (path.length() >= 2 && path.charAt(1) == ':')) {
                throw new UnsafeArchiveException(name + ": absolute names are refused");
            }
            Path resolved = root;
            boolean any = false;
            for (String segment : path.split("/")) {
                if (segment.isEmpty() || segment.equals(".")) {
                    continue;
                }
                if (segment.equals("..")) {
                    throw new UnsafeArchiveException(name + ": names that climb out with '..' are refused");
                }
                if (segment.indexOf(':') >= 0) {
                    throw new UnsafeArchiveException(name + ": ':' in a name is refused");
                }
                resolved = resolved.resolve(segment);
                any = true;
            }
            resolved = resolved.normalize();
            if (!resolved.startsWith(root)) {
                throw new UnsafeArchiveException(name + ": would be written outside the target");
            }
            return any ? Optional.of(resolved) : Optional.empty();
        }

        /** Makes a path's parents and checks, on disk, that they really are inside the target. */
        private void prepareParent(Path path, String name) throws IOException {
            Path parent = path.getParent();
            Files.createDirectories(parent);
            if (!parent.toRealPath().startsWith(realRoot)) {
                throw new UnsafeArchiveException(name + ": its directory leads outside the target through a link");
            }
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new UnsafeArchiveException(name + ": a directory is already there");
            }
            Files.deleteIfExists(path);
        }

        void directory(String name) throws IOException {
            Optional<Path> path = resolve(name);
            if (path.isEmpty()) {
                return;
            }
            Files.createDirectories(path.get());
            if (!path.get().toRealPath().startsWith(realRoot)) {
                throw new UnsafeArchiveException(name + ": leads outside the target through a link");
            }
            directories++;
        }

        void file(String name, InputStream content, int mode) throws IOException {
            Optional<Path> resolved = resolve(name);
            if (resolved.isEmpty()) {
                throw new UnsafeArchiveException("a file entry names the target directory itself");
            }
            Path path = resolved.get();
            prepareParent(path, name);
            long written = 0;
            try (InputStream in = content;
                    OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                byte[] chunk = new byte[65_536];
                int read;
                while ((read = in.read(chunk)) >= 0) {
                    written += read;
                    if (written > limits.maxEntryBytes() || bytes + written > limits.maxTotalBytes()) {
                        throw new UnsafeArchiveException(name + ": the archive unpacks larger than its limits");
                    }
                    out.write(chunk, 0, read);
                }
            }
            bytes += written;
            files++;
            if (mode >= 0) {
                applyMode(path, mode);
            }
        }

        void symlink(String name, String target) throws IOException {
            Optional<Path> resolved = resolve(name);
            if (resolved.isEmpty()) {
                throw new UnsafeArchiveException("a link entry names the target directory itself");
            }
            Path path = resolved.get();
            checkLinkTarget(name, path, target);
            prepareParent(path, name);
            try {
                Files.createSymbolicLink(path, Path.of(target.replace('\\', '/')));
                links.add(path);
            } catch (UnsupportedOperationException | FileSystemException unsupported) {
                // Windows without the symlink privilege: copy the file the link names once the archive is unpacked.
                deferredLinks.add(new String[] {name, target});
            }
        }

        void hardlink(String name, String target) throws IOException {
            Optional<Path> resolved = resolve(name);
            Optional<Path> source = resolve(target);
            if (resolved.isEmpty() || source.isEmpty()) {
                throw new UnsafeArchiveException(name + ": a hard link to or from the target directory");
            }
            if (!Files.isRegularFile(source.get(), LinkOption.NOFOLLOW_LINKS)) {
                throw new UnsafeArchiveException(name + ": hard links only to a file already extracted");
            }
            prepareParent(resolved.get(), name);
            long size = Files.size(source.get());
            if (size > limits.maxEntryBytes() || bytes + size > limits.maxTotalBytes()) {
                throw new UnsafeArchiveException(name + ": the archive unpacks larger than its limits");
            }
            Files.copy(source.get(), resolved.get(), StandardCopyOption.COPY_ATTRIBUTES);
            bytes += size;
            files++;
        }

        private void checkLinkTarget(String name, Path link, String target) throws UnsafeArchiveException {
            String normal = target.replace('\\', '/');
            if (normal.isEmpty() || normal.indexOf('\0') >= 0 || normal.startsWith("/")
                    || (normal.length() >= 2 && normal.charAt(1) == ':')) {
                throw new UnsafeArchiveException(name + ": links to absolute paths are refused");
            }
            Path resolved = link.getParent().resolve(normal).normalize();
            if (!resolved.startsWith(root)) {
                throw new UnsafeArchiveException(name + ": its link leads outside the target");
            }
        }

        private void applyMode(Path path, int mode) throws IOException {
            if (!posix) {
                return;
            }
            Set<PosixFilePermission> permissions = EnumSet.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE);
            if ((mode & 0100) != 0) {
                permissions.add(PosixFilePermission.OWNER_EXECUTE);
            }
            if ((mode & 0040) != 0) {
                permissions.add(PosixFilePermission.GROUP_READ);
            }
            if ((mode & 0010) != 0) {
                permissions.add(PosixFilePermission.GROUP_EXECUTE);
            }
            if ((mode & 0004) != 0) {
                permissions.add(PosixFilePermission.OTHERS_READ);
            }
            if ((mode & 0001) != 0) {
                permissions.add(PosixFilePermission.OTHERS_EXECUTE);
            }
            Files.setPosixFilePermissions(path, permissions);
        }

        Extraction finish() throws IOException {
            // A link may name a file that arrived after it, so copies stand in for links only once all have arrived.
            for (int pass = 0; pass < 8 && !deferredLinks.isEmpty(); pass++) {
                List<String[]> waiting = new ArrayList<>(deferredLinks);
                deferredLinks.clear();
                for (String[] pending : waiting) {
                    Path path = resolve(pending[0]).orElseThrow();
                    Path source = path.getParent().resolve(pending[1].replace('\\', '/')).normalize();
                    if (Files.isRegularFile(source)) {
                        Files.copy(source, path, StandardCopyOption.REPLACE_EXISTING);
                        bytes += Files.size(path);
                        files++;
                    } else {
                        deferredLinks.add(pending);
                    }
                }
            }
            if (!deferredLinks.isEmpty()) {
                throw new IOException(deferredLinks.get(0)[0] + ": links to nothing the archive holds");
            }
            // Every link is followed once on disk: a chain of links that is inside by name but outside in fact is
            // removed and refused.
            for (Path link : links) {
                Path real;
                try {
                    real = link.toRealPath();
                } catch (NoSuchFileException dangling) {
                    continue;
                }
                if (!real.startsWith(realRoot)) {
                    Files.deleteIfExists(link);
                    throw new UnsafeArchiveException(root.relativize(link) + ": its link leads outside the target");
                }
            }
            return new Extraction(root, files, directories, links.size(), bytes);
        }
    }
}
