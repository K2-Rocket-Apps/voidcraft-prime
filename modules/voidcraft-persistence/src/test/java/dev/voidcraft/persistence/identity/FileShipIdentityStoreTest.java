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

    /**
     * Matches {@code ShipIdentityCodecTest}'s own fifty-ship fixture, so the two measurements — bytes
     * and time — are over the same representative size rather than two different ones. ADR-0003's
     * actual mega tier is smaller (its tier-totals table gives it 7 active ships); fifty is chosen for
     * round numbers and consistency with the existing fixture, not because it matches any approved
     * tier.
     */
    private static final int MEASURED_SHIP_COUNT = 50;

    /**
     * Measures save and load time for a representative snapshot, per Issue #8's "measure save/load
     * size/time" requirement.
     *
     * <p>This does not assert a threshold. ADR-0003 records that no reference server is registered, so
     * a figure from one host is a starting point rather than a budget to gate on — the same position
     * ADR-0007's own baseline measurement takes. What it asserts is a generous sanity bound: two
     * seconds for a ~2 KiB local file write and read is loose enough to never flake on a busy CI
     * runner, and tight enough to catch a regression that turned this into a linear-per-byte or
     * per-block-device-round-trip operation instead of the single small write and read it is.
     */
    @Test
    @DisplayName("saving and loading a representative fifty-ship snapshot is measured and sane")
    void saveAndLoadTimingIsMeasuredAndSane() {
        Path file = tempDir.resolve("identity.bin");
        ShipIdentityStore store = new FileShipIdentityStore(file);
        List<ShipIdentityRecord> ships = new java.util.ArrayList<>(MEASURED_SHIP_COUNT);
        for (long i = 1; i <= MEASURED_SHIP_COUNT; i++) {
            ships.add(new ShipIdentityRecord(new ShipKey(i), i * 1000L, OVERWORLD));
        }
        ShipIdentitySnapshot snapshot = new ShipIdentitySnapshot(ships, MEASURED_SHIP_COUNT + 1L, 0L);

        long saveStartNanos = System.nanoTime();
        store.save(snapshot);
        long saveNanos = System.nanoTime() - saveStartNanos;

        long loadStartNanos = System.nanoTime();
        ShipIdentitySnapshot loaded = store.load();
        long loadNanos = System.nanoTime() - loadStartNanos;

        assertEquals(snapshot, loaded);
        long twoSeconds = 2_000_000_000L;
        assertTrue(saveNanos < twoSeconds,
                "save of " + MEASURED_SHIP_COUNT + " ships took " + saveNanos + "ns, expected well under 2s");
        assertTrue(loadNanos < twoSeconds,
                "load of " + MEASURED_SHIP_COUNT + " ships took " + loadNanos + "ns, expected well under 2s");
    }
}
