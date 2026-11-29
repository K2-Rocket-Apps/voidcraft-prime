package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.planet.PlanetBinding;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0170 A6, the owner's 2026-11-28 report: on Windows every world logged "autobind refused: planet binding
 * durability unavailable" and no ship ever crossed, because Java cannot open a directory as a channel there. These
 * operations fail to open a directory exactly as Windows does ({@link AccessDeniedException}).
 */
class DurablePlanetFileWindowsTest {
    @TempDir Path directory;

    /** The real NIO operations, except that a directory cannot be opened, as on Windows. */
    static final class WindowsDirectories extends DurablePlanetFile.NioOperations {
        int opened;

        WindowsDirectories(boolean directoryForce) { super(directoryForce); }

        @Override FileChannel openDirectory(Path folder) throws IOException {
            opened++;
            throw new AccessDeniedException(folder.toString());
        }
    }

    @Test
    void onlyWindowsHasNoDirectoryForce() {
        assertFalse(DurablePlanetFile.NioOperations.directoryForceAvailable("Windows 11"));
        assertFalse(DurablePlanetFile.NioOperations.directoryForceAvailable("Windows 10"));
        assertTrue(DurablePlanetFile.NioOperations.directoryForceAvailable("Linux"));
        assertTrue(DurablePlanetFile.NioOperations.directoryForceAvailable("Mac OS X"));
    }

    @Test
    void aFreshWindowsWorldBindsEarthAndKeepsItAcrossARestart() {
        // A fresh world has no voidcraft/planet folder yet: creating it was the first directory force, and it threw.
        Path file = directory.resolve("world").resolve("voidcraft").resolve("planet").resolve("bindings.dat");
        WindowsDirectories windows = new WindowsDirectories(false);
        PlanetBindingStore store = new PlanetBindingStore(file, windows);
        store.create(PlanetBindingStoreTest.EARTH_MAP, -30_000_000, -30_000_000, 30_000_000, 30_000_000);

        assertEquals(0, windows.opened, "Windows is never asked to open a directory");
        assertTrue(Files.isRegularFile(file));
        assertEquals(List.of(PlanetBindingStoreTest.EARTH_MAP),
                new PlanetBindingStore(file, new WindowsDirectories(false)).bindings());
    }

    @Test
    void lunaAndMarsBindBesideEarthOnWindows() {
        // The owner's log: after Earth's write failed, Luna and Mars were refused "durability is unresolved".
        Path file = directory.resolve("planet").resolve("bindings.dat");
        PlanetBindingStore store = new PlanetBindingStore(file, new WindowsDirectories(false));
        PlanetBinding luna = new PlanetBinding(new dev.voidcraft.model.celestial.CelestialKey("voidcraft",
                "sol/earth/luna"), 1, new dev.voidcraft.model.space.DimensionKey("voidcraft", "luna"), 40_000, 0, 0, 0);
        PlanetBinding mars = new PlanetBinding(new dev.voidcraft.model.celestial.CelestialKey("voidcraft", "sol/mars"),
                1, new dev.voidcraft.model.space.DimensionKey("voidcraft", "mars"), 80_000, 3_000, 0, 0);
        for (PlanetBinding binding : List.of(PlanetBindingStoreTest.EARTH_MAP, luna, mars)) {
            store.create(binding, -30_000_000, -30_000_000, 30_000_000, 30_000_000);
        }
        assertEquals(List.of(PlanetBindingStoreTest.EARTH_MAP, luna, mars),
                new PlanetBindingStore(file, new WindowsDirectories(false)).bindings());
    }

    @Test
    void elsewhereAnUnavailableDirectoryForceStillRefusesTheBinding() {
        Path file = directory.resolve("world").resolve("voidcraft").resolve("planet").resolve("bindings.dat");
        WindowsDirectories posix = new WindowsDirectories(true);
        PlanetBindingStore store = new PlanetBindingStore(file, posix);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> store.create(
                PlanetBindingStoreTest.EARTH_MAP, -30_000_000, -30_000_000, 30_000_000, 30_000_000));
        assertEquals("planet binding durability unavailable; admission disabled", refused.getMessage());
        assertTrue(refused.getCause() instanceof AccessDeniedException);
        assertTrue(posix.opened > 0);
    }

    @Test
    void theJournalsOwnWritesSucceedOnWindowsToo() throws IOException {
        DurablePlanetFile journal = new DurablePlanetFile(directory.resolve("planet").resolve("journal.dat"),
                new WindowsDirectories(false));
        var first = new dev.voidcraft.model.planet.PlanetTransfer.Bytes(new byte[] {1, 2, 3});
        var second = new dev.voidcraft.model.planet.PlanetTransfer.Bytes(new byte[] {4, 5});
        journal.compareAndWrite(java.util.Optional.empty(), first, 64);
        journal.compareAndWrite(java.util.Optional.of(first), second, 64);
        assertEquals(java.util.Optional.of(second), journal.read(64));
    }
}
