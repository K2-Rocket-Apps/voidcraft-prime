package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileShipIdentityStoreTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("loading a store with no file yet returns the empty snapshot, not an error")
    void loadWithNoFileIsEmpty() {
        ShipIdentityStore store = new FileShipIdentityStore(tempDir.resolve("identity.bin"));
        assertEquals(ShipIdentitySnapshot.EMPTY, store.load());
    }

    @Test
    @DisplayName("a saved snapshot is what the next load returns")
    void saveThenLoadRoundTrips() {
        Path file = tempDir.resolve("identity.bin");
        ShipIdentityStore store = new FileShipIdentityStore(file);
        ShipIdentitySnapshot snapshot = new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(new ShipKey(1), 42L, OVERWORLD)), 2L, 0L);

        store.save(snapshot);

        assertEquals(snapshot, store.load());
    }

    @Test
    @DisplayName("saving creates missing parent directories, since the world save path may not exist yet")
    void saveCreatesParentDirectories() {
        Path file = tempDir.resolve("nested/deeper/identity.bin");
        ShipIdentityStore store = new FileShipIdentityStore(file);

        store.save(ShipIdentitySnapshot.EMPTY);

        assertTrue(Files.exists(file));
    }

    @Test
    @DisplayName("a save leaves no temporary file behind, so a crash between saves cannot leak one")
    void saveLeavesNoTemporaryFile() throws IOException {
        Path file = tempDir.resolve("identity.bin");
        ShipIdentityStore store = new FileShipIdentityStore(file);

        store.save(ShipIdentitySnapshot.EMPTY);

        try (var listing = Files.list(tempDir)) {
            List<Path> entries = listing.toList();
            assertEquals(1, entries.size(), "only the final file should remain: " + entries);
            assertEquals(file, entries.get(0));
        }
    }

    @Test
    @DisplayName("a second save replaces the first, so the store always reflects the latest snapshot")
    void secondSaveReplacesFirst() {
        Path file = tempDir.resolve("identity.bin");
        ShipIdentityStore store = new FileShipIdentityStore(file);
        ShipIdentitySnapshot first =
                new ShipIdentitySnapshot(List.of(new ShipIdentityRecord(new ShipKey(1), 1L, OVERWORLD)), 2L, 0L);
        ShipIdentitySnapshot second = new ShipIdentitySnapshot(
                List.of(
                        new ShipIdentityRecord(new ShipKey(1), 1L, OVERWORLD),
                        new ShipIdentityRecord(new ShipKey(2), 2L, OVERWORLD)),
                3L,
                0L);

        store.save(first);
        store.save(second);

        assertEquals(second, store.load());
    }

    @Test
    @DisplayName("loading a corrupt file fails loudly instead of silently starting empty")
    void loadingCorruptFileFailsLoudly() throws IOException {
        Path file = tempDir.resolve("identity.bin");
        Files.write(file, new byte[] {1, 2, 3, 4, 5});

        ShipIdentityStore store = new FileShipIdentityStore(file);

        assertThrows(CorruptShipIdentityDataException.class, store::load);
        assertTrue(Files.exists(file), "a corrupt file must not be deleted by a failed read");
    }

    @Test
    @DisplayName("an unreadable directory in place of the file is reported, not swallowed as corruption")
    void unreadableDirectoryIsNotConfusedWithCorruption() throws IOException {
        Path file = tempDir.resolve("identity.bin");
        Files.createDirectory(file);

        ShipIdentityStore store = new FileShipIdentityStore(file);

        assertThrows(RuntimeException.class, store::load);
        assertFalse(Files.isRegularFile(file));
    }
}
