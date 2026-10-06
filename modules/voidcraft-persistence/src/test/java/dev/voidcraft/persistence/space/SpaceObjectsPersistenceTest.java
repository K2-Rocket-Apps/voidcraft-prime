package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.SectorLayout;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0108 D8: {@code space-objects.dat} pins a world's space seed and placement generation, beside
 * {@code space.dat} and never inside it, so a world that predates it carries no new risk.
 */
class SpaceObjectsPersistenceTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private final SpaceObjectsCodec codec = new SpaceObjectsCodec();

    private static SpaceObjectsSnapshot snapshot() {
        return SpaceObjectsSnapshot.of(LAYOUT, 0x1234_5678_9ABC_DEF0L, 1);
    }

    /** A version 1 body: span, max index magnitude, seed, generation. */
    private static byte[] versionOneBody(long span, int magnitude, long seed, int generation) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(span);
            out.writeInt(magnitude);
            out.writeLong(seed);
            out.writeInt(generation);
        }
        return bytes.toByteArray();
    }

    /** What a later slice's migration test will build: bytes framed at any schema version. */
    private static byte[] encodeVersion(int version, byte[] body) {
        return SpaceCodec.frame(version, body);
    }

    @Nested
    @DisplayName("round trip")
    class RoundTrip {

        @Test
        @DisplayName("a snapshot decodes to an equal snapshot")
        void equal() {
            assertEquals(snapshot(), codec.decode(codec.encode(snapshot())));
        }

        @Test
        @DisplayName("encoding is deterministic, so two servers write the same bytes")
        void deterministic() {
            assertArrayEquals(codec.encode(snapshot()), codec.encode(snapshot()));
        }

        @Test
        @DisplayName("extreme seeds and generations survive")
        void extremes() {
            for (long seed : new long[] {Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE}) {
                for (int generation : new int[] {1, 2, 99, Integer.MAX_VALUE}) {
                    SpaceObjectsSnapshot extreme = SpaceObjectsSnapshot.of(LAYOUT, seed, generation);
                    assertEquals(extreme, codec.decode(codec.encode(extreme)));
                }
            }
        }

        @Test
        @DisplayName("an unimplemented generation is still a faithful record: the file keeps what it was told")
        void unimplementedGenerationIsKept() {
            assertEquals(99, codec.decode(codec.encode(SpaceObjectsSnapshot.of(LAYOUT, 5L, 99))).generation());
        }

        @Test
        @DisplayName("the layout is recorded and compared")
        void layout() {
            SpaceObjectsSnapshot written = snapshot();
            assertEquals(LAYOUT.spanMetres(), written.layoutSpanMetres());
            assertEquals(LAYOUT.maxIndexMagnitude(), written.layoutMaxIndexMagnitude());
            written.requireLayout(LAYOUT);
            assertThrows(UnsupportedSpaceSchemaException.class,
                    () -> written.requireLayout(new SectorLayout(2_000_000L, 3, 2)));
            assertThrows(UnsupportedSpaceSchemaException.class,
                    () -> written.requireLayout(new SectorLayout(1_000_000L, 5, 2)));
        }
    }

    @Nested
    @DisplayName("refusals")
    class Refusals {

        @Test
        @DisplayName("a flipped byte, a short file and a truncated file are corrupt")
        void corrupt() {
            byte[] good = codec.encode(snapshot());
            byte[] flipped = good.clone();
            flipped[flipped.length - 1] ^= 0x01;
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(flipped));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(new byte[3]));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(new byte[0]));
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        }

        @Test
        @DisplayName("a correctly checksummed file with a trailing byte is corrupt, not silently accepted")
        void trailingByte() throws IOException {
            byte[] body = versionOneBody(1_000_000L, 6, 7L, 1);
            byte[] extra = Arrays.copyOf(body, body.length + 1);
            assertEquals(snapshot().layoutSpanMetres(), codec.decode(encodeVersion(1, body)).layoutSpanMetres());
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(1, extra)));
        }

        @Test
        @DisplayName("a correctly checksummed body that stops short is corrupt")
        void shortBody() throws IOException {
            byte[] body = versionOneBody(1_000_000L, 6, 7L, 1);
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(1, Arrays.copyOf(body, body.length - 1))));
        }

        @Test
        @DisplayName("a generation below 1 can never have been pinned, so the file is corrupt")
        void generationBelowOne() throws IOException {
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(1, versionOneBody(1_000_000L, 6, 7L, 0))));
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(1, versionOneBody(1_000_000L, 6, 7L, -3))));
        }

        @Test
        @DisplayName("a newer schema is refused rather than guessed at, and so is version zero")
        void unsupportedSchema() throws IOException {
            byte[] body = versionOneBody(1_000_000L, 6, 7L, 1);
            UnsupportedSpaceSchemaException newer = assertThrows(UnsupportedSpaceSchemaException.class,
                    () -> codec.decode(encodeVersion(SpaceObjectsCodec.CURRENT_VERSION + 1, body)));
            assertTrue(newer.getMessage().contains("schema"), newer.getMessage());
            assertThrows(UnsupportedSpaceSchemaException.class, () -> codec.decode(encodeVersion(0, body)));
        }
    }

    @Nested
    @DisplayName("migration")
    class Migration {

        @Test
        @DisplayName("a hand-built schema 1 file loads: this is the scaffold slice 2 extends with schema 2")
        void versionOneLoads() throws IOException {
            SpaceObjectsSnapshot loaded =
                    codec.decode(encodeVersion(1, versionOneBody(1_000_000L, 6, 0xABCDL, 1)));
            assertEquals(1_000_000L, loaded.layoutSpanMetres());
            assertEquals(6, loaded.layoutMaxIndexMagnitude());
            assertEquals(0xABCDL, loaded.spaceSeed());
            assertEquals(1, loaded.generation());
        }

        @Test
        @DisplayName("this build writes schema 1, and a schema 1 file's bytes are exactly what this build writes")
        void currentVersionIsOne() throws IOException {
            assertEquals(1, SpaceObjectsCodec.CURRENT_VERSION);
            assertArrayEquals(
                    encodeVersion(1, versionOneBody(LAYOUT.spanMetres(), LAYOUT.maxIndexMagnitude(),
                            0x1234_5678_9ABC_DEF0L, 1)),
                    codec.encode(snapshot()));
        }
    }

    @Nested
    @DisplayName("the file store")
    class Store {

        @Test
        @DisplayName("a missing file loads as empty")
        void missing(@TempDir Path dir) {
            assertEquals(Optional.empty(), new FileSpaceObjectsStore(dir, codec).load());
        }

        @Test
        @DisplayName("save then load returns the snapshot, creating the directory")
        void saveThenLoad(@TempDir Path dir) {
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(dir.resolve("voidcraft"), codec);
            store.save(snapshot());
            assertEquals(Optional.of(snapshot()), store.load());
            assertTrue(Files.exists(dir.resolve("voidcraft").resolve("space-objects.dat")));
        }

        @Test
        @DisplayName("an overwrite leaves no temporary file behind")
        void overwrite(@TempDir Path dir) throws IOException {
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(dir, codec);
            store.save(snapshot());
            SpaceObjectsSnapshot other = SpaceObjectsSnapshot.of(LAYOUT, 99L, 1);
            store.save(other);
            assertEquals(Optional.of(other), store.load());
            try (Stream<Path> files = Files.list(dir)) {
                assertEquals(List.of("space-objects.dat"), files.map(path -> path.getFileName().toString()).toList());
            }
        }

        @Test
        @DisplayName("a corrupt file is reported and kept on disk, never replaced")
        void corruptIsKept(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("space-objects.dat");
            Files.write(file, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(dir, codec);
            assertThrows(CorruptSpaceDataException.class, store::load);
            assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12}, Files.readAllBytes(file));
        }

        @Test
        @DisplayName("space.dat and space-objects.dat load independently: one corrupt file never stops the other")
        void independentFiles(@TempDir Path dir) throws IOException {
            FileSpaceStore registry = new FileSpaceStore(dir, new SpaceCodec());
            registry.save(SpaceSnapshot.of(LAYOUT, List.of(), List.of(), List.of()));
            FileSpaceObjectsStore objects = new FileSpaceObjectsStore(dir, codec);
            objects.save(snapshot());

            Files.write(dir.resolve("space-objects.dat"), new byte[] {9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
            assertTrue(registry.load().isPresent());
            assertThrows(CorruptSpaceDataException.class, objects::load);

            objects.save(snapshot());
            Files.write(dir.resolve("space.dat"), new byte[] {9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
            assertThrows(CorruptSpaceDataException.class, registry::load);
            assertEquals(Optional.of(snapshot()), objects.load());
        }

        @Test
        @DisplayName("an unreadable directory is an exception naming the file, not a silent empty world")
        void unreadable(@TempDir Path dir) throws IOException {
            Path blocker = dir.resolve("not-a-directory");
            Files.write(blocker, new byte[] {0});
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(blocker, codec);
            assertThrows(java.io.UncheckedIOException.class, () -> store.save(snapshot()));
            assertFalse(Files.isDirectory(blocker));
        }
    }
}
