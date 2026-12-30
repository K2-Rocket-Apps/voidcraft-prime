package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: a runtime archive unpacks only inside its directory, keeping executables executable. */
class ArchivesTest {

    @TempDir
    Path temp;

    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    @Test
    @DisplayName("a tarball's files, directories, links, long names and executable bits are all unpacked")
    void tarRoundTrip() throws IOException {
        String longDir = "pkg/" + "deep-directory-name/".repeat(6);
        Tar tar = new Tar()
                .dir("pkg/", false)
                .file("pkg/bin/tool", "#!/bin/sh\necho hi from the archive\n", 0755, false)
                .file("pkg/lib/libx.so.1", "library", 0644, false)
                .symlink("pkg/lib/libx.so", "libx.so.1")
                .hardlink("pkg/bin/tool-copy", "pkg/bin/tool")
                .pax(Map.of("path", longDir + "pax-named.txt"))
                .file("ignored-by-pax", "pax body", 0644, false)
                .gnuLongName(longDir + "gnu-named.txt")
                .file("ignored-by-gnu", "gnu body", 0644, true)
                .prefixed("pkg/prefixed/" + "p".repeat(90), "file.txt", "prefixed body");
        Path archive = write("rt.tar.gz", tar.gzip());
        Path root = temp.resolve("out");
        Archives.Extraction done = Archives.extract(archive, root);
        assertEquals("library", read(root.resolve("pkg/lib/libx.so.1")));
        assertEquals("#!/bin/sh\necho hi from the archive\n", read(root.resolve("pkg/bin/tool-copy")));
        assertEquals("pax body", read(root.resolve(longDir + "pax-named.txt")));
        assertEquals("gnu body", read(root.resolve(longDir + "gnu-named.txt")));
        assertEquals("prefixed body", read(root.resolve("pkg/prefixed/" + "p".repeat(90) + "/file.txt")));
        assertFalse(Files.exists(root.resolve("ignored-by-pax")));
        if (POSIX) {
            assertEquals(6, done.files());
            assertEquals(1, done.links());
            assertTrue(Files.isSymbolicLink(root.resolve("pkg/lib/libx.so")));
            assertEquals("library", read(root.resolve("pkg/lib/libx.so")));
            Set<PosixFilePermission> tool = Files.getPosixFilePermissions(root.resolve("pkg/bin/tool"));
            assertTrue(tool.contains(PosixFilePermission.OWNER_EXECUTE), tool.toString());
            assertFalse(Files.getPosixFilePermissions(root.resolve("pkg/lib/libx.so.1"))
                    .contains(PosixFilePermission.OWNER_EXECUTE));
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("an unpacked program runs: the executable bit survived")
    void unpackedProgramRuns() throws Exception {
        Path archive = write("run.tar.gz", new Tar().file("bin/hello", "#!/bin/sh\nprintf unpacked\n", 0755, false)
                .gzip());
        Path root = temp.resolve("run");
        Archives.extract(archive, root);
        Process process = new ProcessBuilder(root.resolve("bin/hello").toString()).start();
        assertEquals("unpacked", new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertEquals(0, process.waitFor());
    }

    @Test
    @DisplayName("a zip's Unix modes come from its central directory: executables, links and plain files")
    void zipModes() throws IOException {
        Map<String, Object[]> entries = new LinkedHashMap<>();
        entries.put("share/", new Object[] {"", 0040755});
        entries.put("bin/run", new Object[] {"#!/bin/sh\necho run\n", 0100755});
        entries.put("lib/a.so", new Object[] {"a", 0100644});
        entries.put("lib/link.so", new Object[] {"a.so", 0120777});
        Path archive = write("w.whl", zip(entries, true));
        assertEquals(0100755, Archives.unixModes(archive).get("bin/run"));
        Path root = temp.resolve("zip");
        Archives.Extraction done = Archives.extract(archive, root);
        assertEquals("a", read(root.resolve("lib/a.so")));
        assertTrue(Files.isDirectory(root.resolve("share")));
        Path link = root.resolve("lib/link.so");
        assertEquals("a", read(link));
        if (POSIX || Files.isSymbolicLink(link)) {
            assertTrue(Files.isSymbolicLink(link));
            assertEquals(1, done.links());
            assertEquals(2, done.files());
        } else {
            // An unprivileged Windows process materializes the target as a separate regular file.
            assertTrue(Files.isRegularFile(link, LinkOption.NOFOLLOW_LINKS));
            assertFalse(Files.isSameFile(link, root.resolve("lib/a.so")));
            assertEquals(0, done.links());
            assertEquals(3, done.files());
        }
        if (POSIX) {
            assertTrue(Files.isExecutable(root.resolve("bin/run")));
            assertFalse(Files.getPosixFilePermissions(root.resolve("lib/a.so"))
                    .contains(PosixFilePermission.OWNER_EXECUTE));
        }
    }

    @Test
    @DisplayName("a zip made without Unix modes, as the Windows builds are, still unpacks")
    void zipWithoutModes() throws IOException {
        Map<String, Object[]> entries = new LinkedHashMap<>();
        entries.put("llama-server.exe", new Object[] {"MZ", 0});
        Path archive = write("win.zip", zip(entries, false));
        assertTrue(Archives.unixModes(archive).isEmpty());
        Path root = temp.resolve("win");
        Archives.extract(archive, root);
        assertEquals("MZ", read(root.resolve("llama-server.exe")));
    }

    @Test
    @DisplayName("names that are absolute, climb with '..', or name a drive are refused in both formats")
    void unsafeNames() throws IOException {
        for (String name : List.of("../evil.txt", "/abs/evil.txt", "a/../../evil.txt", "C:/evil.txt", "..\\evil.txt",
                "ok/..\\..\\evil.txt", "a/b:stream")) {
            Path root = temp.resolve("names").resolve(Integer.toString(Math.abs(name.hashCode())));
            Path tar = write("n" + Math.abs(name.hashCode()) + ".tar.gz",
                    new Tar().file(name, "x", 0644, false).gzip());
            assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(tar, root), name);
            Map<String, Object[]> entries = new LinkedHashMap<>();
            entries.put(name, new Object[] {"x", 0100644});
            Path zip = write("n" + Math.abs(name.hashCode()) + ".zip", zip(entries, true));
            assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(zip, root), name);
        }
        assertNothingOutside(temp.resolve("names"));
        assertFalse(Files.exists(temp.resolve("evil.txt")));
    }

    @Test
    @DisplayName("a link to an absolute path or out of the target is refused")
    void unsafeLinks() throws IOException {
        for (String target : List.of("/etc/passwd", "../../outside", "../x", "C:/Windows")) {
            Path root = temp.resolve("links").resolve("inner" + Math.abs(target.hashCode()));
            Path tar = write("l" + Math.abs(target.hashCode()) + ".tar.gz",
                    new Tar().symlink("link", target).gzip());
            assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(tar, root), target);
            assertFalse(Files.exists(root.resolve("link"), LinkOption.NOFOLLOW_LINKS));
        }
        Path inside = temp.resolve("links").resolve("ok");
        Archives.extract(write("ok.tar.gz", new Tar().file("a/real.txt", "r", 0644, false)
                .symlink("b/up.txt", "../a/real.txt").gzip()), inside);
        if (POSIX) {
            assertEquals("r", read(inside.resolve("b/up.txt")), "a '..' that stays inside is allowed");
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    @DisplayName("links that look inside by name but lead outside on disk are caught, whether written through or not")
    void chainedLinksAreCaught() throws IOException {
        Path outer = Files.createDirectories(temp.resolve("chain"));
        Path root = outer.resolve("inner");
        Path through = write("through.tar.gz", new Tar().symlink("d2", ".").symlink("d1", "d2/..")
                .file("d1/escaped.txt", "x", 0644, false).gzip());
        assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(through, root));
        assertFalse(Files.exists(outer.resolve("escaped.txt")), "nothing was written outside");

        Path root2 = outer.resolve("inner2");
        Path linkOnly = write("linkonly.tar.gz", new Tar().symlink("d2", ".").symlink("d1", "d2/..").gzip());
        assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(linkOnly, root2));
        assertFalse(Files.exists(root2.resolve("d1"), LinkOption.NOFOLLOW_LINKS), "the escaping link is removed");
    }

    @Test
    @DisplayName("devices, FIFOs, a hard link to nothing extracted, a bad checksum and an unknown format are refused")
    void otherRefusals() throws IOException {
        Path root = temp.resolve("other");
        assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(write("char-device.tar.gz",
                new Tar().raw("dev", '3', new byte[0], 0644, "", false).gzip()), root));
        assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(write("fifo.tar.gz",
                new Tar().raw("fifo", '6', new byte[0], 0644, "", false).gzip()), root));
        assertThrows(Archives.UnsafeArchiveException.class, () -> Archives.extract(write("hl.tar.gz",
                new Tar().hardlink("copy", "missing").gzip()), root));
        byte[] corrupt = new Tar().file("a.txt", "a", 0644, false).bytes();
        corrupt[0] = 'b';
        assertThrows(IOException.class, () -> Archives.extract(write("bad.tar.gz", gzip(corrupt)), root));
        assertThrows(IOException.class, () -> Archives.extract(write("plain.txt",
                "not an archive".getBytes(StandardCharsets.UTF_8)), root));
    }

    @Test
    @DisplayName("entry counts and sizes are bounded by what is actually written")
    void limits() throws IOException {
        Path many = write("many.tar.gz", new Tar().file("a", "1", 0644, false).file("b", "2", 0644, false)
                .file("c", "3", 0644, false).gzip());
        assertThrows(Archives.UnsafeArchiveException.class,
                () -> Archives.extract(many, temp.resolve("many"), new Archives.Limits(2, 1_000, 1_000)));
        Path big = write("big.tar.gz", new Tar().file("big", "x".repeat(11), 0644, false).gzip());
        assertThrows(Archives.UnsafeArchiveException.class,
                () -> Archives.extract(big, temp.resolve("big"), new Archives.Limits(10, 1_000, 10)));
        assertThrows(Archives.UnsafeArchiveException.class,
                () -> Archives.extract(big, temp.resolve("big2"), new Archives.Limits(10, 10, 1_000)));
    }

    @Test
    @DisplayName("pax records are read by their declared lengths")
    void paxRecords() throws IOException {
        byte[] data = (record("path", "a/b c.txt") + record("linkpath", "x=y")).getBytes(StandardCharsets.UTF_8);
        Map<String, String> parsed = Archives.parsePax(data);
        assertEquals("a/b c.txt", parsed.get("path"));
        assertEquals("x=y", parsed.get("linkpath"));
        assertThrows(IOException.class, () -> Archives.parsePax("99 path=x\n".getBytes(StandardCharsets.UTF_8)));
    }

    // --------------------------------------------------------------------------------------------------------------

    private Path write(String name, byte[] bytes) throws IOException {
        Path path = temp.resolve("archives").resolve(name);
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
        return path;
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static void assertNothingOutside(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            assertTrue(walk.noneMatch(p -> p.getFileName().toString().startsWith("evil")), "nothing named evil");
        }
    }

    private static String record(String key, String value) {
        String body = " " + key + "=" + value + "\n";
        int length = body.length() + 1;
        while (Integer.toString(length).length() + body.length() != length) {
            length++;
        }
        return length + body;
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(bytes);
        }
        return out.toByteArray();
    }

    /**
     * A zip whose central directory says it was made on Unix with these modes, as Python's wheel tool writes it;
     * {@link ZipOutputStream} cannot set modes, so its central directory is patched afterwards.
     */
    private static byte[] zip(Map<String, Object[]> entries, boolean unix) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Object[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(((String) entry.getValue()[0]).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        byte[] bytes = out.toByteArray();
        if (!unix) {
            return bytes;
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int eocd = bytes.length - 22;
        while (buffer.getInt(eocd) != 0x06054b50) {
            eocd--;
        }
        int at = buffer.getInt(eocd + 16);
        while (buffer.getInt(at) == 0x02014b50) {
            int nameLength = buffer.getShort(at + 28) & 0xffff;
            int extra = buffer.getShort(at + 30) & 0xffff;
            int comment = buffer.getShort(at + 32) & 0xffff;
            String name = new String(bytes, at + 46, nameLength, StandardCharsets.UTF_8);
            int mode = (Integer) entries.get(name)[1];
            buffer.putShort(at + 4, (short) ((3 << 8) | 20));
            buffer.putInt(at + 38, mode << 16);
            at += 46 + nameLength + extra + comment;
        }
        return bytes;
    }

    /** Writes ustar, GNU and pax headers the way GNU tar and bsdtar do. */
    private static final class Tar {

        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Tar file(String name, String content, int mode, boolean gnu) {
            return raw(name, '0', content.getBytes(StandardCharsets.UTF_8), mode, "", gnu);
        }

        Tar dir(String name, boolean gnu) {
            return raw(name, '5', new byte[0], 0755, "", gnu);
        }

        Tar symlink(String name, String target) {
            return raw(name, '2', new byte[0], 0777, target, false);
        }

        Tar hardlink(String name, String target) {
            return raw(name, '1', new byte[0], 0644, target, false);
        }

        Tar pax(Map<String, String> records) {
            StringBuilder body = new StringBuilder();
            records.forEach((key, value) -> body.append(record(key, value)));
            return raw("PaxHeaders/x", 'x', body.toString().getBytes(StandardCharsets.UTF_8), 0644, "", false);
        }

        Tar gnuLongName(String name) {
            byte[] bytes = (name + "\0").getBytes(StandardCharsets.UTF_8);
            return raw("././@LongLink", 'L', bytes, 0644, "", true);
        }

        Tar prefixed(String prefix, String name, String content) {
            byte[] data = content.getBytes(StandardCharsets.UTF_8);
            byte[] header = header(name, 0644, data.length, '0', "", false);
            put(header, 345, prefix, 155);
            checksum(header);
            out.writeBytes(header);
            out.writeBytes(data);
            out.writeBytes(new byte[(512 - data.length % 512) % 512]);
            return this;
        }

        Tar raw(String name, char type, byte[] data, int mode, String link, boolean gnu) {
            byte[] header = header(name, mode, data.length, type, link, gnu);
            checksum(header);
            out.writeBytes(header);
            out.writeBytes(data);
            out.writeBytes(new byte[(512 - data.length % 512) % 512]);
            return this;
        }

        byte[] bytes() {
            ByteArrayOutputStream whole = new ByteArrayOutputStream();
            whole.writeBytes(out.toByteArray());
            whole.writeBytes(new byte[1024]);
            return whole.toByteArray();
        }

        byte[] gzip() throws IOException {
            return ArchivesTest.gzip(bytes());
        }

        private static byte[] header(String name, int mode, long size, char type, String link, boolean gnu) {
            byte[] header = new byte[512];
            put(header, 0, name, 100);
            put(header, 100, String.format("%07o", mode), 8);
            put(header, 108, "0000000", 8);
            put(header, 116, "0000000", 8);
            put(header, 124, String.format("%011o", size), 12);
            put(header, 136, String.format("%011o", 1_761_264_000L), 12);
            header[156] = (byte) type;
            put(header, 157, link, 100);
            if (gnu) {
                put(header, 257, "ustar  ", 8);
            } else {
                put(header, 257, "ustar", 6);
                put(header, 263, "00", 2);
            }
            return header;
        }

        private static void checksum(byte[] header) {
            for (int i = 148; i < 156; i++) {
                header[i] = ' ';
            }
            long sum = 0;
            for (byte b : header) {
                sum += b & 0xff;
            }
            put(header, 148, String.format("%06o", sum), 7);
            header[154] = 0;
            header[155] = ' ';
        }

        private static void put(byte[] header, int offset, String text, int length) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > length) {
                throw new IllegalArgumentException("too long for its field: " + text);
            }
            System.arraycopy(bytes, 0, header, offset, bytes.length);
        }
    }
}
