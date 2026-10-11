package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.Discovery;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.ship.ShipKey;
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

    private static Discovery discovery(long actor, String key) {
        int colon = key.indexOf(':');
        return new Discovery(new ActorKey(actor), new CelestialKey(key.substring(0, colon), key.substring(colon + 1)));
    }

    private static VesselBinding binding(String key, long ship) {
        int colon = key.indexOf(':');
        return new VesselBinding(new CelestialKey(key.substring(0, colon), key.substring(colon + 1)),
                new ShipKey(ship));
    }

    /**
     * A version 3 body: the pin, a count of states with none written, then the discoveries and bindings given, each
     * with the count it is to claim.
     */
    private static byte[] versionThreeBody(int stateCount, int discoveryCount, long[] actors, String[] objects,
            int bindingCount, String[] vessels, long[] ships) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(LAYOUT.spanMetres());
            out.writeInt(LAYOUT.maxIndexMagnitude());
            out.writeLong(7L);
            out.writeInt(1);
            out.writeInt(stateCount);
            out.writeInt(discoveryCount);
            for (int i = 0; i < actors.length; i++) {
                out.writeLong(actors[i]);
                writeKey(out, objects[i]);
            }
            out.writeInt(bindingCount);
            for (int i = 0; i < vessels.length; i++) {
                writeKey(out, vessels[i]);
                out.writeLong(ships[i]);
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
            SpaceObjectsSnapshot written = snapshot().withRecords(states, snapshot().discoveries(),
                    snapshot().bindings());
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
            assertEquals(snapshot().withRecords(states, snapshot().discoveries(), snapshot().bindings()),
                    snapshot().withRecords(shuffled, snapshot().discoveries(), snapshot().bindings()));
            assertArrayEquals(codec.encode(snapshot().withRecords(states, snapshot().discoveries(),
                    snapshot().bindings())),
                    codec.encode(snapshot().withRecords(shuffled, snapshot().discoveries(), snapshot().bindings())));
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
            assertSame(immutable, snapshot().withRecords(immutable, snapshot().discoveries(),
                    snapshot().bindings()).states());
            List<ObjectState> backwards = new ArrayList<>(sorted);
            Collections.reverse(backwards);
            assertEquals(snapshot().withRecords(immutable, snapshot().discoveries(), snapshot().bindings()),
                    snapshot().withRecords(backwards, snapshot().discoveries(), snapshot().bindings()));
        }

        @Test
        @DisplayName("two records for one key cannot be built, and a file that has two is corrupt")
        void duplicateKeys() throws IOException {
            assertThrows(IllegalArgumentException.class, () -> snapshot().withRecords(
                    List.of(state("voidcraft:a/g1/0.0.0", true), state("voidcraft:a/g1/0.0.0", false)),
                            snapshot().discoveries(), snapshot().bindings()));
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
            SpaceObjectsSnapshot read = codec.decode(codec.encode(snapshot().withRecords(List.of(future),
                    snapshot().discoveries(), snapshot().bindings())));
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
        @DisplayName("this build writes schema 3: schema 1's fields, then a count of zero states, of zero discoveries "
                + "and of zero bindings")
        void currentVersionIsThree() throws IOException {
            assertEquals(3, SpaceObjectsCodec.CURRENT_VERSION);
            byte[] one = versionOneBody(LAYOUT.spanMetres(), LAYOUT.maxIndexMagnitude(), 0x1234_5678_9ABC_DEF0L, 1);
            byte[] three = Arrays.copyOf(one, one.length + 3 * Integer.BYTES);
            assertArrayEquals(encodeVersion(3, three), codec.encode(snapshot()));
        }

        @Test
        @DisplayName("a schema 1 file migrates without losing the pin, holds no states, and is written back as "
                + "schema 3 that reads to the same thing")
        void versionOneMigrates() throws IOException {
            byte[] legacy = encodeVersion(1, versionOneBody(1_000_000L, 6, 0xABCDL, 7));
            SpaceObjectsSnapshot migrated = codec.decode(legacy);
            assertEquals(0xABCDL, migrated.spaceSeed());
            assertEquals(7, migrated.generation());
            assertEquals(List.of(), migrated.states());
            byte[] rewritten = codec.encode(migrated.withRecords(List.of(state("voidcraft:rocks/g7/1.2.0", true)),
                    migrated.discoveries(), migrated.bindings()));
            assertTrue(!Arrays.equals(legacy, rewritten));
            SpaceObjectsSnapshot reread = codec.decode(rewritten);
            assertEquals(0xABCDL, reread.spaceSeed());
            assertEquals(7, reread.generation());
            assertEquals(1, reread.states().size());
            assertArrayEquals(rewritten, codec.encode(reread), "schema 3 is stable under a second round trip");
        }
    }

    @Nested
    @DisplayName("migration from schema 2 (slice 3)")
    class Migration2To3 {

        private byte[] schemaTwo() throws IOException {
            return encodeVersion(2, versionTwoBody(2, new String[] {"voidcraft:a/g1/0.0.0", "voidcraft:b/g1/1.0.0"},
                    new long[] {5, 9}));
        }

        @Test
        @DisplayName("a hand-built schema 2 file decodes to the same pin and the same two states, with no "
                + "discoveries and no bindings")
        void decodes() throws IOException {
            SpaceObjectsSnapshot migrated = codec.decode(schemaTwo());
            assertEquals(LAYOUT.spanMetres(), migrated.layoutSpanMetres());
            assertEquals(7L, migrated.spaceSeed());
            assertEquals(1, migrated.generation());
            assertEquals(2, migrated.states().size());
            assertEquals(5, migrated.states().get(0).radiusMetres());
            assertEquals(9, migrated.states().get(1).radiusMetres());
            assertEquals(List.of(), migrated.discoveries());
            assertEquals(List.of(), migrated.bindings());
        }

        @Test
        @DisplayName("it re-encodes as schema 3, and reads back to the same snapshot")
        void reencodesAsSchemaThree() throws IOException {
            SpaceObjectsSnapshot migrated = codec.decode(schemaTwo());
            byte[] rewritten = codec.encode(migrated);
            assertEquals(3, ((rewritten[8] & 0xFF) << 24) | ((rewritten[9] & 0xFF) << 16)
                    | ((rewritten[10] & 0xFF) << 8) | (rewritten[11] & 0xFF), "the frame's version");
            assertEquals(migrated, codec.decode(rewritten));
        }

        @Test
        @DisplayName("adding a discovery and a binding keeps the pin and both states exactly as schema 2 wrote them")
        void keepsSliceTwosBytes() throws IOException {
            byte[] legacy = schemaTwo();
            SpaceObjectsSnapshot migrated = codec.decode(legacy);
            SpaceObjectsSnapshot grown = migrated.withRecords(migrated.states(),
                    List.of(discovery(11, "voidcraft:cradle_current")), List.of(binding("voidcraft:harness", 4)));
            byte[] rewritten = codec.encode(grown);
            SpaceObjectsSnapshot reread = codec.decode(rewritten);
            assertEquals(migrated.states(), reread.states());
            assertEquals(7L, reread.spaceSeed());
            assertEquals(List.of(discovery(11, "voidcraft:cradle_current")), reread.discoveries());
            assertEquals(List.of(binding("voidcraft:harness", 4)), reread.bindings());
            // Everything up to the end of schema 2's states is the same bytes, so a slice 2 reader's section is
            // exactly what this build wrote for it.
            byte[] legacyBody = Arrays.copyOfRange(legacy, 12, legacy.length);
            assertArrayEquals(legacyBody, Arrays.copyOfRange(rewritten, 12, 12 + legacyBody.length));
        }

        @Test
        @DisplayName("a schema 1 file migrates too")
        void schemaOne() throws IOException {
            SpaceObjectsSnapshot migrated = codec.decode(
                    encodeVersion(1, versionOneBody(1_000_000L, 6, 0xABCDL, 7)));
            assertEquals(List.of(), migrated.discoveries());
            assertEquals(List.of(), migrated.bindings());
            assertEquals(0xABCDL, migrated.spaceSeed());
        }

        @Test
        @DisplayName("withRecords replaces all three kinds of record, and can keep two of them")
        void withers() {
            SpaceObjectsSnapshot full = snapshot().withRecords(List.of(state("voidcraft:a/g1/0.0.0", true)),
                    List.of(discovery(11, "voidcraft:c")), List.of(binding("voidcraft:v", 3)));
            SpaceObjectsSnapshot restated = full.withRecords(List.of(), full.discoveries(), full.bindings());
            assertEquals(List.of(discovery(11, "voidcraft:c")), restated.discoveries());
            assertEquals(List.of(binding("voidcraft:v", 3)), restated.bindings());
            assertEquals(List.of(), restated.states());
        }
    }

    @Nested
    @DisplayName("schema 3: discoveries and vessel bindings")
    class Schema3 {

        @Test
        @DisplayName("records already in the file's order are kept as the very same lists (a pass that checks, not a "
                + "sort and a copy), any other order is sorted, and a repeated pair or vessel is refused (review I1)")
        void inOrderIsNotRebuilt() {
            List<Discovery> ordered = List.of(discovery(5, "voidcraft:a"), discovery(5, "voidcraft:b"),
                    discovery(9, "voidcraft:a"));
            List<VesselBinding> bindings = List.of(binding("voidcraft:one", 1), binding("voidcraft:two", 2));
            SpaceObjectsSnapshot kept = new SpaceObjectsSnapshot(1_000_000L, 6, 7L, 1, List.of(), ordered, bindings);
            assertTrue(kept.discoveries() == ordered, "the ledger's own immutable snapshot is not copied");
            assertTrue(kept.bindings() == bindings);
            SpaceObjectsSnapshot sorted = new SpaceObjectsSnapshot(1_000_000L, 6, 7L, 1, List.of(),
                    List.of(ordered.get(2), ordered.get(0), ordered.get(1)),
                    List.of(bindings.get(1), bindings.get(0)));
            assertEquals(ordered, sorted.discoveries());
            assertEquals(bindings, sorted.bindings());
            assertThrows(IllegalArgumentException.class, () -> new SpaceObjectsSnapshot(1_000_000L, 6, 7L, 1,
                    List.of(), List.of(ordered.get(0), ordered.get(0)), List.of()));
            assertThrows(IllegalArgumentException.class, () -> new SpaceObjectsSnapshot(1_000_000L, 6, 7L, 1,
                    List.of(), List.of(), List.of(bindings.get(0), bindings.get(0))));
            assertThrows(IllegalArgumentException.class, () -> new SpaceObjectsSnapshot(1_000_000L, 6, 7L, 1,
                    List.of(), List.of(), List.of(binding("voidcraft:one", 1), binding("voidcraft:two", 1))));
        }

        @Test
        @DisplayName("1,000 states, 1,000 discoveries by 50 players and 40 bindings round trip, and the bytes do not "
                + "depend on the order they were supplied in")
        void roundTrip() {
            List<ObjectState> states = new ArrayList<>();
            for (int i = 0; i < 1_000; i++) {
                states.add(state("voidcraft:rocks/g1/" + i + ".0.0", i % 2 == 0));
            }
            List<Discovery> discoveries = new ArrayList<>();
            for (int actor = 1; actor <= 50; actor++) {
                for (int object = 0; object < 20; object++) {
                    discoveries.add(discovery(actor * 7L, "voidcraft:current_" + object));
                }
            }
            List<VesselBinding> bindings = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                bindings.add(binding("voidcraft:vessel_" + i, 100L + i));
            }
            SpaceObjectsSnapshot snapshot = snapshot().withRecords(states, discoveries, bindings);
            SpaceObjectsSnapshot read = codec.decode(codec.encode(snapshot));
            assertEquals(snapshot, read);
            assertEquals(1_000, read.discoveries().size());
            assertEquals(40, read.bindings().size());
            List<Discovery> shuffledDiscoveries = new ArrayList<>(discoveries);
            List<VesselBinding> shuffledBindings = new ArrayList<>(bindings);
            Collections.shuffle(shuffledDiscoveries, new java.util.Random(1));
            Collections.shuffle(shuffledBindings, new java.util.Random(2));
            assertArrayEquals(codec.encode(snapshot), codec.encode(
                    snapshot().withRecords(states, shuffledDiscoveries, shuffledBindings)));
        }

        @Test
        @DisplayName("a repeated discovery, vessel or ship cannot be built, and a file that has one is corrupt")
        void repeats() throws IOException {
            assertThrows(IllegalArgumentException.class, () -> snapshot().withRecords(List.of(),
                    List.of(discovery(5, "voidcraft:c"), discovery(5, "voidcraft:c")), List.of()));
            assertThrows(IllegalArgumentException.class, () -> snapshot().withRecords(List.of(), List.of(),
                    List.of(binding("voidcraft:v", 3), binding("voidcraft:v", 4))));
            assertThrows(IllegalArgumentException.class, () -> snapshot().withRecords(List.of(), List.of(),
                    List.of(binding("voidcraft:v", 3), binding("voidcraft:w", 3))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 2,
                    new long[] {5, 5}, new String[] {"voidcraft:c", "voidcraft:c"}, 0, new String[0], new long[0]))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 0,
                    new long[0], new String[0], 2, new String[] {"voidcraft:v", "voidcraft:v"}, new long[] {3, 4}))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 0,
                    new long[0], new String[0], 2, new String[] {"voidcraft:v", "voidcraft:w"}, new long[] {3, 3}))));
        }

        @Test
        @DisplayName("a player of zero or less, and a ship in the reserved band, are corrupt")
        void invalidIds() throws IOException {
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 1,
                    new long[] {0}, new String[] {"voidcraft:c"}, 0, new String[0], new long[0]))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 1,
                    new long[] {-5}, new String[] {"voidcraft:c"}, 0, new String[0], new long[0]))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 0,
                    new long[0], new String[0], 1, new String[] {"voidcraft:v"}, new long[] {0}))));
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, versionThreeBody(0, 0,
                    new long[0], new String[0], 1, new String[] {"voidcraft:v"},
                    new long[] {ShipKey.FIRST_RESERVED_VALUE}))));
            byte[] good = versionThreeBody(0, 1, new long[] {5}, new String[] {"voidcraft:c"}, 1,
                    new String[] {"voidcraft:v"}, new long[] {3});
            assertEquals(1, codec.decode(encodeVersion(3, good)).discoveries().size());
        }

        @Test
        @DisplayName("truncation and a trailing byte in the new sections are corrupt")
        void malformed() throws IOException {
            byte[] good = versionThreeBody(0, 1, new long[] {5}, new String[] {"voidcraft:c"}, 1,
                    new String[] {"voidcraft:v"}, new long[] {3});
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(3, Arrays.copyOf(good, good.length - 1))));
            assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(3, Arrays.copyOf(good, good.length + 1))));
            byte[] noBindingSection = Arrays.copyOf(good, 8 + 4 + 8 + 4 + 4 + 4 + 8 + 2 + 9 + 2 + 1);
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(encodeVersion(3, noBindingSection)),
                    "a schema 3 file without its bindings count is truncated");
        }

        @Test
        @DisplayName("a count past the ceiling, and three sections that together pass it, are corrupt for the ceiling")
        void ceilings() throws IOException {
            int ceiling = ContentLimits.CEILING_DURABLE_STATE_RECORDS;
            CorruptSpaceDataException discoveries = assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(3, versionThreeBody(0, ceiling + 1, new long[0], new String[0],
                            0, new String[0], new long[0]))));
            assertTrue(discoveries.getMessage().contains("ceiling"), discoveries.getMessage());
            CorruptSpaceDataException bindings = assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(3, versionThreeBody(0, 0, new long[0], new String[0],
                            ceiling + 1, new String[0], new long[0]))));
            assertTrue(bindings.getMessage().contains("ceiling"), bindings.getMessage());
            // 131,073 discoveries written out, then a claim of 131,072 bindings: 262,145 records in all.
            int half = ceiling / 2 + 1;
            long[] actors = new long[half];
            String[] objects = new String[half];
            for (int i = 0; i < half; i++) {
                actors[i] = i + 1L;
                objects[i] = "voidcraft:c";
            }
            CorruptSpaceDataException total = assertThrows(CorruptSpaceDataException.class,
                    () -> codec.decode(encodeVersion(3, versionThreeBody(0, half, actors, objects, ceiling / 2,
                            new String[0], new long[0]))));
            assertTrue(total.getMessage().contains("ceiling"), "refused for the wrong reason: " + total.getMessage());
        }

        @Test
        @DisplayName("a newer schema than this build reads is refused for its version, schema 4 included")
        void newerIsRefused() throws IOException {
            byte[] body = versionThreeBody(0, 0, new long[0], new String[0], 0, new String[0], new long[0]);
            UnsupportedSpaceSchemaException newer = assertThrows(UnsupportedSpaceSchemaException.class,
                    () -> codec.decode(encodeVersion(4, body)));
            assertTrue(newer.getMessage().contains("4"), newer.getMessage());
            assertEquals(3, SpaceObjectsCodec.CURRENT_VERSION);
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
            SpaceObjectsSnapshot written = snapshot().withRecords(List.of(state("voidcraft:a/g1/0.0.0", true)),
                    snapshot().discoveries(), snapshot().bindings());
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
