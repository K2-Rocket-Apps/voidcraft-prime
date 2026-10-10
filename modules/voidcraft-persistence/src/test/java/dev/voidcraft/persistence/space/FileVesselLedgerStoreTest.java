package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileVesselLedgerStoreTest {

    @TempDir
    Path directory;

    private static VesselLedgerSnapshot one() {
        return VesselLedgerSnapshot.empty().with(new VesselLedgerRecord(new CelestialKey("voidcraft", "skiff"), 1,
                VesselRecordState.STANDING, 99L, 5L));
    }

    @Test
    @DisplayName("a world with no file loads as empty, and a save then a load returns what was saved")
    void roundTrip() {
        FileVesselLedgerStore store = new FileVesselLedgerStore(directory, new VesselLedgerCodec());
        assertEquals(Optional.empty(), store.load());
        store.save(one());
        assertEquals(Optional.of(one()), store.load());
        assertTrue(Files.exists(directory.resolve("space-vessels.dat")));
    }

    @Test
    @DisplayName("a save leaves no temporary file behind")
    void noTemporaryFile() throws IOException {
        new FileVesselLedgerStore(directory, new VesselLedgerCodec()).save(one());
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count(), "only space-vessels.dat");
        }
        assertFalse(Files.exists(directory.resolve("space-vessels.dat.tmp")));
    }

    @Test
    @DisplayName("a corrupt file throws on load and is still byte for byte what it was")
    void corruptIsKept() throws IOException {
        Path file = directory.resolve("space-vessels.dat");
        byte[] junk = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17};
        Files.write(file, junk);
        FileVesselLedgerStore store = new FileVesselLedgerStore(directory, new VesselLedgerCodec());
        assertThrows(CorruptSpaceDataException.class, store::load);
        assertArrayEquals(junk, Files.readAllBytes(file));
    }

    @Test
    @DisplayName("a file past a megabyte is refused as corrupt without being read, and is left as it was")
    void oversizeIsRefused() throws IOException {
        Path file = directory.resolve("space-vessels.dat");
        try (java.io.RandomAccessFile huge = new java.io.RandomAccessFile(file.toFile(), "rw")) {
            huge.setLength(FileVesselLedgerStore.MAX_FILE_BYTES + 1);
        }
        FileVesselLedgerStore store = new FileVesselLedgerStore(directory, new VesselLedgerCodec());
        assertThrows(CorruptSpaceDataException.class, store::load);
        assertEquals(FileVesselLedgerStore.MAX_FILE_BYTES + 1, Files.size(file));
    }

    @Test
    @DisplayName("a save into a directory that cannot be written throws, not silently loses the ledger")
    void unwritable() throws IOException {
        Path blocker = directory.resolve("not-a-directory");
        Files.write(blocker, new byte[] {0});
        FileVesselLedgerStore store = new FileVesselLedgerStore(blocker.resolve("inside"),
                new VesselLedgerCodec());
        assertThrows(UncheckedIOException.class, () -> store.save(one()));
    }
}
