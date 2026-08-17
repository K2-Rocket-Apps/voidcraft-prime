package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionId;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The space file: exact round trips, a real version-1 migration, and a refusal for every way the
 * bytes can be wrong.
 *
 * <p>"Exact" is the interesting word. Registry positions are whole metres in a {@code long}, so a
 * save and a load produce the same value rather than the same value to within a tolerance, and
 * the assertions below are equality on the record.
 */
class SpacePersistenceTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");

    private final SpaceCodec codec = new SpaceCodec();

    private static SpaceSnapshot snapshot(List<SpaceTransition> transitions) {
        return new SpaceSnapshot(
                1_000_000L,
                6,
                List.of(new SystemDescriptor(
                        SOL, new CelestialPoint(-1L, 2L, -3L), new SectorIndex(1, -2, 3),
                        100_000L)),
                List.of(
                        CelestialBody.anchored(SOL, CelestialKind.STAR, SOL,
                                new CelestialPoint(-1L, 2L, -3L), 696_000_000L),
                        CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                                new OrbitElements(SOL, 149_597_870_700L, 24_000L, 137L, 42, 1_234),
                                6_371_000L)),
                transitions);
    }

    private static SpaceTransition transition() {
        return new SpaceTransition(
                new TransitionId(9), new ShipKey(4), new SectorIndex(1, -2, 3),
                new SectorIndex(2, -2, 3), new WorldPoint(2_000_000.5, 64.25, 3_000_000.75),
                TransitionStage.COMMITTED, new TickStamp(4_242L));
    }

    @Nested
    @DisplayName("round trip")
    class RoundTrip {

        @Test
        @DisplayName("a registry and its in-flight transitions come back exactly")
        void exact() {
            SpaceSnapshot original = snapshot(List.of(transition()));
            assertEquals(original, codec.decode(codec.encode(original)));
        }

        @Test
        @DisplayName("registry metres survive at the bound, without rounding")
        void extremeCoordinates() {
            SpaceSnapshot original = new SpaceSnapshot(
                    1_000_000L, 6,
                    List.of(new SystemDescriptor(SOL,
                            new CelestialPoint(CelestialPoint.MAX_METRES,
                                    -CelestialPoint.MAX_METRES, 0L),
                            SectorIndex.ORIGIN, 1L)),
                    List.of(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL,
                            new CelestialPoint(CelestialPoint.MAX_METRES,
                                    -CelestialPoint.MAX_METRES, 0L), 1L)),
                    List.of());
            SpaceSnapshot back = codec.decode(codec.encode(original));
            assertEquals(CelestialPoint.MAX_METRES, back.systems().get(0).origin().x());
            assertEquals(-CelestialPoint.MAX_METRES, back.systems().get(0).origin().y());
        }

        @Test
        @DisplayName("an empty registry round-trips rather than failing")
        void empty() {
            SpaceSnapshot original =
                    new SpaceSnapshot(1_000_000L, 6, List.of(), List.of(), List.of());
            assertEquals(original, codec.decode(codec.encode(original)));
        }

        @Test
        @DisplayName("encoding is deterministic, so a save with no changes writes the same bytes")
        void deterministic() {
            SpaceSnapshot original = snapshot(List.of(transition()));
            assertEquals(
                    List.of(codec.encode(original).length),
                    List.of(codec.encode(original).length));
            assertTrue(java.util.Arrays.equals(codec.encode(original), codec.encode(original)));
        }
    }

    @Nested
    @DisplayName("migration")
    class Migration {

        @Test
        @DisplayName("a version-1 file loads with no in-flight transitions")
        void versionOneLoadsCold() {
            SpaceSnapshot original = snapshot(List.of(transition()));
            SpaceSnapshot migrated = codec.decode(SpaceCodec.encodeVersionOne(original));
            assertEquals(original.systems(), migrated.systems());
            assertEquals(original.bodies(), migrated.bodies());
            assertEquals(List.of(), migrated.transitions(),
                    "a build that could not write transitions cannot have left one in flight");
        }

        @Test
        @DisplayName("a newer schema is refused rather than partially read")
        void newerSchemaRefused() {
            byte[] future = SpaceCodec.frame(
                    SpaceCodec.CURRENT_VERSION + 1, new byte[] {1, 2, 3, 4});
            assertThrows(UnsupportedSpaceSchemaException.class, () -> codec.decode(future));
        }
    }

    @Nested
    @DisplayName("refusals")
    class Refusals {

        @Test
        @DisplayName("a flipped bit fails the checksum")
        void checksumMismatch() {
            byte[] bytes = codec.encode(snapshot(List.of()));
            bytes[bytes.length - 1] ^= 0x01;
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(bytes));
        }

        @Test
        @DisplayName("a truncated file is refused")
        void truncated() {
            byte[] bytes = codec.encode(snapshot(List.of()));
            byte[] cut = new byte[bytes.length / 2];
            System.arraycopy(bytes, 0, cut, 0, cut.length);
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(cut));
        }

        @Test
        @DisplayName("bytes too short to hold a frame are refused")
        void tooShort() {
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(new byte[] {1, 2}));
        }

        @Test
        @DisplayName("an absurd collection length is refused before anything is allocated for it")
        void absurdLength() {
            byte[] body = new byte[] {
                0, 0, 0, 0, 0, 15, 66, 64,
                0, 0, 0, 6,
                0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff,
            };
            byte[] framed = SpaceCodec.frame(SpaceCodec.CURRENT_VERSION, body);
            assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed));
        }

        @Test
        @DisplayName("an unknown enum ordinal is refused rather than defaulted")
        void unknownOrdinal() {
            // A hand-built body: span, lattice magnitude, no systems, one body whose key is a:b
            // and whose kind ordinal is 127. The kind is read before anything after it, so the
            // guard fires on the ordinal rather than on the truncation that follows.
            byte[] body = new byte[] {
                0, 0, 0, 0, 0, 15, 66, 64,
                0, 0, 0, 6,
                0, 0, 0, 0,
                0, 0, 0, 1,
                0, 1, 'a', 0, 1, 'b',
                0x00, 0x00, 0x00, 0x7f,
            };
            byte[] framed = SpaceCodec.frame(SpaceCodec.CURRENT_VERSION, body);
            CorruptSpaceDataException refused = assertThrows(
                    CorruptSpaceDataException.class, () -> codec.decode(framed));
            assertTrue(refused.getMessage().contains("kind ordinal 127"),
                    "the refusal must name the ordinal, got: " + refused.getMessage());
        }
    }

    @Nested
    @DisplayName("file store")
    class Store {

        @Test
        @DisplayName("a missing file is empty rather than an error")
        void missingFile(@TempDir Path directory) {
            assertEquals(Optional.empty(),
                    new FileSpaceStore(directory.resolve("world"), codec).load());
        }

        @Test
        @DisplayName("a saved snapshot loads back, and the directory is created on demand")
        void saveAndLoad(@TempDir Path directory) throws Exception {
            FileSpaceStore store = new FileSpaceStore(directory.resolve("world"), codec);
            SpaceSnapshot original = snapshot(List.of(transition()));
            store.save(original);
            assertEquals(Optional.of(original), store.load());
            assertTrue(Files.exists(directory.resolve("world").resolve("space.dat")));
        }

        @Test
        @DisplayName("a second save replaces the first and leaves no temp file behind")
        void overwrite(@TempDir Path directory) throws Exception {
            FileSpaceStore store = new FileSpaceStore(directory, codec);
            store.save(snapshot(List.of(transition())));
            SpaceSnapshot second = snapshot(List.of());
            store.save(second);
            assertEquals(Optional.of(second), store.load());
            try (var entries = Files.list(directory)) {
                assertEquals(List.of("space.dat"),
                        entries.map(path -> path.getFileName().toString()).sorted().toList());
            }
        }

        @Test
        @DisplayName("a corrupt file is reported and left on disk for an operator to look at")
        void corruptFileIsNotDeleted(@TempDir Path directory) throws Exception {
            FileSpaceStore store = new FileSpaceStore(directory, codec);
            store.save(snapshot(List.of()));
            Path file = directory.resolve("space.dat");
            byte[] bytes = Files.readAllBytes(file);
            bytes[bytes.length - 1] ^= 0x01;
            Files.write(file, bytes);
            assertThrows(CorruptSpaceDataException.class, store::load);
            assertTrue(Files.exists(file), "a corrupt registry must be preserved, not replaced");
        }
    }
}
