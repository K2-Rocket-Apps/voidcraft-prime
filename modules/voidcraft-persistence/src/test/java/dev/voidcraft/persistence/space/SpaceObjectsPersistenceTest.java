package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.space.SectorLayout;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0109 D8: {@code space-objects.dat} pins a world's space seed and placement generation, beside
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

    private static ObjectState state(String key, boolean realized) {
        return state(key, realized, !realized);
    }

    private static ObjectState state(String key, boolean realized, boolean modified) {
        int colon = key.indexOf(':');
        return new ObjectState(new CelestialKey(key.substring(0, colon), key.substring(colon + 1)), realized,
                modified, 24, 99L, 10, 20, 30);
    }

    private static void writeKey(DataOutputStream out, String key) throws IOException {
        int colon = key.indexOf(':');
        for (String part : new String[] {key.substring(0, colon), key.substring(colon + 1)}) {
            byte[] ascii = part.getBytes(StandardCharsets.US_ASCII);
            out.writeShort(ascii.length);
            out.write(ascii);
        }
    }

    /** A version 2 body: the pin, then {@code count} claimed records of which the given ones are written. */
    private static byte[] versionTwoBody(int count, String[] keys, long[] radii) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(LAYOUT.spanMetres());
            out.writeInt(LAYOUT.maxIndexMagnitude());
            out.writeLong(7L);
            out.writeInt(1);
            out.writeInt(count);
            for (int i = 0; i < keys.length; i++) {
                writeKey(out, keys[i]);
                out.writeByte(0);
                out.writeLong(radii[i]);
                out.writeLong(5L);
                out.writeInt(0);
                out.writeInt(0);
                out.writeInt(0);
            }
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
        @DisplayName("the 36 bytes a pre-change world wrote decode to generation 1 and the pinned seed")
        void aPreChangeFileStillReads() throws IOException {
            byte[] written;
            try (InputStream in = getClass().getResourceAsStream("/space/pre-change-world/space-objects.dat")) {
                written = in.readAllBytes();
            }
            assertEquals(36, written.length);
            assertEquals("00000000ecf2f7f70000000100000000000f424000000006375d04ebac33887700000001",
                    HexFormat.of().formatHex(written));
            SpaceObjectsSnapshot snapshot = codec.decode(written);
            assertEquals(new SpaceObjectsSnapshot(1_000_000L, 6, 0x375d04ebac338877L, ObjectGeneration.G1), snapshot);
            assertEquals(snapshot, codec.decode(codec.encode(snapshot)), "re-encoding is faithful");
        }

        @Test
        @DisplayName("generation 2 is a faithful record too")
        void generationTwo() {
            assertEquals(ObjectGeneration.G2,
                    codec.decode(codec.encode(SpaceObjectsSnapshot.of(LAYOUT, 5L, ObjectGeneration.G2))).generation());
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
    @DisplayName("object state (schema 2)")
    class States {

        @Test
        @DisplayName("a thousand records, including negative cells and every flag combination, round trip exactly")
        void roundTrip() {
            List<ObjectState> states = new ArrayList<>();
            for (int i = 0; i < 1_000; i++) {
                states.add(state("voidcraft:cradle_rocks/g1/" + (i - 500) + "." + (i * 7 % 301 - 150) + "." + (i % 3),
                        i % 2 == 0, i % 4 < 2));
            }
            SpaceObjectsSnapshot written = snapshot().withStates(states);
            SpaceObjectsSnapshot read = codec.decode(codec.encode(written));
            assertEquals(written, read);
            assertEquals(1_000, read.states().size());
            ObjectState sample = read.states().stream().filter(s -> s.key().path().endsWith("/g1/-500.-150.0"))
                    .findFirst().orElseThrow();
            assertEquals(24, sample.radiusMetres());
            assertEquals(99L, sample.seed());
            assertEquals(20, sample.centreY());
        }

        @Test
        @DisplayName("the bytes are a function of the content, not of the order the records were handed over in")
        void orderIndependent() {
            List<ObjectState> states = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                states.add(state("voidcraft:rocks/g1/" + i + ".0.0", i % 2 == 0));
            }
            List<ObjectState> shuffled = new ArrayList<>(states);
            Collections.shuffle(shuffled, new java.util.Random(11));
            assertEquals(snapshot().withStates(states), snapshot().withStates(shuffled));
            assertArrayEquals(codec.encode(snapshot().withStates(states)),
                    codec.encode(snapshot().withStates(shuffled)));
        }

        @Test
        @DisplayName("records already in key order are held as they are, not copied or sorted again, and the "
                + "same records in another order give the same snapshot (review I3)")
        void sortedInputIsKept() {
            List<ObjectState> sorted = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                sorted.add(state(String.format("voidcraft:rocks/g1/%02d.0.0", i), false));
            }
            List<ObjectState> immutable = List.copyOf(sorted);
            assertSame(immutable, snapshot().withStates(immutable).states());
            List<ObjectState> backwards = new ArrayList<>(sorted);
            Collections.reverse(backwards);
            assertEquals(snapshot().withStates(immutable), snapshot().withStates(backwards));
        }

        @Test
        @DisplayName("two records for one key cannot be built, and a file that has two is corrupt")
        void duplicateKeys() throws IOException {
            assertThrows(IllegalArgumentException.class, () -> snapshot().withStates(
                    List.of(state("voidcraft:a/g1/0.0.0", true), state("voidcraft:a/g1/0.0.0", false))));
            byte[] body = versionTwoBody(2, new String[] {"voidcraft:a/g1/0.0.0", "voidcraft:a/g1/0.0.0"},
                    new long[] {5, 5});
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(2, body)));
        }

        @Test
        @DisplayName("a count past the durable-state ceiling is corrupt before a record is read")
        void overCount() throws IOException {
            byte[] body = versionTwoBody(ContentLimits.CEILING_DURABLE_STATE_RECORDS + 1, new String[0],
                    new long[0]);
            CorruptSpaceDataException refused = assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(2, body)));
            assertTrue(refused.getMessage().contains("ceiling"),
                    "refused for the wrong reason: " + refused.getMessage());
            byte[] atCeiling = versionTwoBody(ContentLimits.CEILING_DURABLE_STATE_RECORDS, new String[0],
                    new long[0]);
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(2, atCeiling)),
                    "a count that is allowed but has no records behind it is truncated");
        }

        @Test
        @DisplayName("a radius out of range, a truncated record and a trailing byte are corrupt")
        void malformed() throws IOException {
            byte[] badRadius = versionTwoBody(1, new String[] {"voidcraft:a/g1/0.0.0"}, new long[] {0});
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(2, badRadius)));
            byte[] good = versionTwoBody(1, new String[] {"voidcraft:a/g1/0.0.0"}, new long[] {5});
            assertEquals(1, codec.decode(encodeVersion(2, good)).states().size());
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(2, Arrays.copyOf(good, good.length - 1))));
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(2, Arrays.copyOf(good, good.length + 1))));
        }

        @Test
        @DisplayName("state for a generation this build lacks is kept in the file and written back untouched")
        void unknownGenerationIsKept() {
            ObjectState future = state("voidcraft:rocks/g99/1.1.0", true);
            SpaceObjectsSnapshot read = codec.decode(codec.encode(snapshot().withStates(List.of(future))));
            assertEquals(List.of(future), read.states());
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
        @DisplayName("this build writes schema 2: schema 1's fields, then a count of zero states")
        void currentVersionIsTwo() throws IOException {
            assertEquals(2, SpaceObjectsCodec.CURRENT_VERSION);
            byte[] one = versionOneBody(LAYOUT.spanMetres(), LAYOUT.maxIndexMagnitude(), 0x1234_5678_9ABC_DEF0L, 1);
            byte[] two = Arrays.copyOf(one, one.length + Integer.BYTES);
            assertArrayEquals(encodeVersion(2, two), codec.encode(snapshot()));
        }

        @Test
        @DisplayName("a schema 1 file migrates without losing the pin, holds no states, and is written back as "
                + "schema 2 that reads to the same thing")
        void versionOneMigrates() throws IOException {
            byte[] legacy = encodeVersion(1, versionOneBody(1_000_000L, 6, 0xABCDL, 7));
            SpaceObjectsSnapshot migrated = codec.decode(legacy);
            assertEquals(0xABCDL, migrated.spaceSeed());
            assertEquals(7, migrated.generation());
            assertEquals(List.of(), migrated.states());
            byte[] rewritten = codec.encode(migrated.withStates(List.of(state("voidcraft:rocks/g7/1.2.0", true))));
            assertTrue(!Arrays.equals(legacy, rewritten));
            SpaceObjectsSnapshot reread = codec.decode(rewritten);
            assertEquals(0xABCDL, reread.spaceSeed());
            assertEquals(7, reread.generation());
            assertEquals(1, reread.states().size());
            assertArrayEquals(rewritten, codec.encode(reread), "schema 2 is stable under a second round trip");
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
        @DisplayName("a file from a newer build is reported and kept on disk, never replaced")
        void newerIsKept(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("space-objects.dat");
            byte[] newer = encodeVersion(SpaceObjectsCodec.CURRENT_VERSION + 1, new byte[] {1, 2, 3, 4});
            Files.write(file, newer);
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(dir, codec);
            assertThrows(UnsupportedSpaceSchemaException.class, store::load);
            assertArrayEquals(newer, Files.readAllBytes(file));
        }

        @Test
        @DisplayName("states survive a save and a load through the file")
        void statesThroughTheFile(@TempDir Path dir) {
            FileSpaceObjectsStore store = new FileSpaceObjectsStore(dir, codec);
            SpaceObjectsSnapshot written = snapshot().withStates(List.of(state("voidcraft:a/g1/0.0.0", true)));
            store.save(written);
            assertEquals(Optional.of(written), store.load());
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
