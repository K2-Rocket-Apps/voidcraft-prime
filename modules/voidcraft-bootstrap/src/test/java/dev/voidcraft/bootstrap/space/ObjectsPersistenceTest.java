package dev.voidcraft.bootstrap.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.persistence.space.DebouncedWriter;
import dev.voidcraft.persistence.space.FileSpaceObjectsStore;
import dev.voidcraft.persistence.space.SpaceObjectsCodec;
import dev.voidcraft.persistence.space.SpaceObjectsSnapshot;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0109 D8: a corrupt or newer-schema file is never overwritten, by the loader or by the writer, and
 * procedural content is off for that run.
 */
class ObjectsPersistenceTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final SpaceObjectsCodec CODEC = new SpaceObjectsCodec();

    private static SpaceObjectsSnapshot snapshotWithState() {
        return SpaceObjectsSnapshot.of(LAYOUT, 42L, 1).withRecords(List.of(new ObjectState(
                new CelestialKey("voidcraft", "cradle_rocks/g1/1.2.0"), true, false, 24, 5L, 100, 100, 100)),
                List.of(), List.of());
    }

    private static ObjectsPersistence open(Path dir) {
        return new ObjectsPersistence(new FileSpaceObjectsStore(dir, CODEC), LAYOUT, 20, 100, SILENT);
    }

    private static final DebouncedWriter.Listener SILENT = new DebouncedWriter.Listener() {
        @Override
        public void failed(RuntimeException failure, long failuresInARow) {
        }

        @Override
        public void recovered(long failuresInARow) {
        }
    };

    /** The file frame: an 8-byte CRC-32 of the payload, then the payload, a 4-byte schema version and the body. */
    private static byte[] framed(int version, byte[] body) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(version);
            out.write(body);
        }
        CRC32 checksum = new CRC32();
        checksum.update(payload.toByteArray());
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(file)) {
            out.writeLong(checksum.getValue());
            out.write(payload.toByteArray());
        }
        return file.toByteArray();
    }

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

    private static List<String> files(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            return list.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    @Nested
    @DisplayName("a file that cannot be used is never overwritten")
    class NeverOverwritten {

        private void assertUntouched(Path dir, byte[] bytes) throws IOException {
            Files.write(dir.resolve("space-objects.dat"), bytes);
            try (ObjectsPersistence persistence = open(dir)) {
                assertFalse(persistence.loaded().usable());
                assertFalse(persistence.loaded().reason().isEmpty());
                assertEquals(Optional.empty(), persistence.pin(() -> snapshotWithState()));
                persistence.submit(snapshotWithState());
                persistence.submit(snapshotWithState());
            }
            assertArrayEquals(bytes, Files.readAllBytes(dir.resolve("space-objects.dat")));
            assertEquals(List.of("space-objects.dat"), files(dir), "no temporary file either");
        }

        @Test
        @DisplayName("corrupt bytes")
        void corrupt(@TempDir Path dir) throws IOException {
            assertUntouched(dir, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13});
        }

        @Test
        @DisplayName("a file from a newer build, schema 4")
        void newer(@TempDir Path dir) throws IOException {
            assertUntouched(dir, framed(4, versionOneBody(LAYOUT.spanMetres(), LAYOUT.maxIndexMagnitude(), 7L, 1)));
        }

        @Test
        @DisplayName("a file written under another sector lattice")
        void otherLattice(@TempDir Path dir) throws IOException {
            SpaceObjectsSnapshot other = new SpaceObjectsSnapshot(2_000_000L, 3, 7L, 1);
            assertUntouched(dir, CODEC.encode(other));
        }

        @Test
        @DisplayName("an empty file")
        void empty(@TempDir Path dir) throws IOException {
            assertUntouched(dir, new byte[0]);
        }
    }

    @Nested
    @DisplayName("a file that can be used")
    class Usable {

        @Test
        @DisplayName("a world with no file is usable, and the pin it is given is saved at once")
        void created(@TempDir Path dir) throws IOException {
            try (ObjectsPersistence persistence = open(dir)) {
                assertTrue(persistence.loaded().usable());
                assertEquals(Optional.empty(), persistence.loaded().snapshot());
                SpaceObjectsSnapshot pin = SpaceObjectsSnapshot.of(LAYOUT, 99L, 1);
                assertEquals(Optional.of(pin), persistence.pin(() -> pin));
                assertEquals(Optional.of(pin), new FileSpaceObjectsStore(dir, CODEC).load());
            }
        }

        @Test
        @DisplayName("an existing file's pin and states are the ones loaded, and the creator is not called")
        void existing(@TempDir Path dir) {
            new FileSpaceObjectsStore(dir, CODEC).save(snapshotWithState());
            AtomicInteger created = new AtomicInteger();
            try (ObjectsPersistence persistence = open(dir)) {
                assertEquals(Optional.of(snapshotWithState()), persistence.pin(() -> {
                    created.incrementAndGet();
                    return SpaceObjectsSnapshot.of(LAYOUT, 1L, 1);
                }));
            }
            assertEquals(0, created.get());
        }

        @Test
        @DisplayName("a schema 1 file keeps its pin, and the first submit rewrites it as schema 2 with the states")
        void migration(@TempDir Path dir) throws IOException {
            Files.write(dir.resolve("space-objects.dat"),
                    framed(1, versionOneBody(LAYOUT.spanMetres(), LAYOUT.maxIndexMagnitude(), 0xBEEFL, 1)));
            try (ObjectsPersistence persistence = open(dir)) {
                assertTrue(persistence.loaded().usable());
                SpaceObjectsSnapshot pin = persistence.pin(() -> SpaceObjectsSnapshot.of(LAYOUT, 1L, 1)).orElseThrow();
                assertEquals(0xBEEFL, pin.spaceSeed());
                assertEquals(List.of(), pin.states());
                persistence.submit(pin.withRecords(snapshotWithState().states(), pin.discoveries(), pin.bindings()));
            }
            SpaceObjectsSnapshot reread = new FileSpaceObjectsStore(dir, CODEC).load().orElseThrow();
            assertEquals(0xBEEFL, reread.spaceSeed());
            assertEquals(1, reread.states().size());
        }

        @Test
        @DisplayName("an unchanged schema 2 file stays schema 2 on disk byte for byte, and the first submit with a "
                + "discovery rewrites it as schema 3 with the pin and states intact")
        void schemaTwoThenThree(@TempDir Path dir) throws IOException {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(body)) {
                out.writeLong(LAYOUT.spanMetres());
                out.writeInt(LAYOUT.maxIndexMagnitude());
                out.writeLong(0xBEEFL);
                out.writeInt(1);
                out.writeInt(1);
                byte[] namespace = "voidcraft".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                byte[] path = "rocks/g1/1.2.0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                out.writeShort(namespace.length);
                out.write(namespace);
                out.writeShort(path.length);
                out.write(path);
                out.writeByte(1);
                out.writeLong(24);
                out.writeLong(5L);
                out.writeInt(1);
                out.writeInt(2);
                out.writeInt(3);
            }
            byte[] schemaTwo = framed(2, body.toByteArray());
            Files.write(dir.resolve("space-objects.dat"), schemaTwo);
            try (ObjectsPersistence persistence = open(dir)) {
                assertTrue(persistence.loaded().usable());
                SpaceObjectsSnapshot pin = persistence.pin(() -> SpaceObjectsSnapshot.of(LAYOUT, 1L, 1)).orElseThrow();
                assertEquals(1, pin.states().size());
                assertEquals(List.of(), pin.discoveries());
            }
            assertArrayEquals(schemaTwo, Files.readAllBytes(dir.resolve("space-objects.dat")),
                    "nothing changed, so nothing was written: the file is still schema 2");
            try (ObjectsPersistence persistence = open(dir)) {
                SpaceObjectsSnapshot pin = persistence.pin(() -> SpaceObjectsSnapshot.of(LAYOUT, 1L, 1)).orElseThrow();
                persistence.submit(pin.withRecords(pin.states(), List.of(new dev.voidcraft.model.content.Discovery(
                        new dev.voidcraft.model.actor.ActorKey(11), new CelestialKey("voidcraft", "cradle_current"))),
                        List.of()));
            }
            SpaceObjectsSnapshot reread = new FileSpaceObjectsStore(dir, CODEC).load().orElseThrow();
            assertEquals(0xBEEFL, reread.spaceSeed());
            assertEquals(1, reread.states().size());
            assertEquals(1, reread.discoveries().size());
            byte[] now = Files.readAllBytes(dir.resolve("space-objects.dat"));
            assertEquals(3, java.nio.ByteBuffer.wrap(now, 8, 4).getInt(), "the frame's schema version");
        }

        @Test
        @DisplayName("submit goes to disk off the caller's thread and close flushes the last one")
        void submitAndClose(@TempDir Path dir) {
            ObjectsPersistence persistence = new ObjectsPersistence(new FileSpaceObjectsStore(dir, CODEC), LAYOUT,
                    60_000, 60_000, SILENT);
            persistence.pin(() -> SpaceObjectsSnapshot.of(LAYOUT, 1L, 1));
            persistence.submit(snapshotWithState());
            assertTrue(new FileSpaceObjectsStore(dir, CODEC).load().orElseThrow().states().isEmpty(),
                    "nothing is written inside the quiet window");
            persistence.close();
            assertEquals(1, new FileSpaceObjectsStore(dir, CODEC).load().orElseThrow().states().size());
        }
    }
}
