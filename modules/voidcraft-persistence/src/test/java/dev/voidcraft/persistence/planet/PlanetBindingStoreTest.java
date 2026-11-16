package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.space.DimensionKey;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetBindingStoreTest {
    static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    static final PlanetBinding EARTH_MAP = PlanetBinding.atSpawn(EARTH, 1, OVERWORLD, 145_000, 5_800, -1, -17);
    @TempDir Path directory;

    private PlanetBindingStore store() {
        return new PlanetBindingStore(directory.resolve("bindings.dat"), new PlanetJournalTest.TestOperations(""));
    }

    @Test
    void bindingSurvivesChangedSpawnAndLookWithoutRewritingFrozenMap() throws Exception {
        PlanetBindingStore first = store();
        assertEquals(EARTH_MAP, first.create(EARTH_MAP, -30_000_000, -30_000_000, 30_000_000, 30_000_000));
        byte[] original = Files.readAllBytes(directory.resolve("bindings.dat"));
        PlanetBinding changed = PlanetBinding.atSpawn(EARTH, 1, OVERWORLD, 140_000, 4_000, 10_000, 20_000);
        PlanetBindingStore restarted = store();
        assertEquals(EARTH_MAP, restarted.create(changed, -30_000_000, -30_000_000, 30_000_000, 30_000_000));
        assertArrayEquals(original, Files.readAllBytes(directory.resolve("bindings.dat")));
        assertEquals(EARTH_MAP, restarted.bindings().get(0));
    }

    @Test
    void conflictsAreRefusedBeforeWritingAndSecondBodyNeedsItsOwnSurface() throws Exception {
        PlanetBindingStore store = store();
        store.create(EARTH_MAP, -1_000_000, -1_000_000, 1_000_000, 1_000_000);
        byte[] original = Files.readAllBytes(directory.resolve("bindings.dat"));
        PlanetBinding revision = new PlanetBinding(EARTH, 2, OVERWORLD, 145_000, 5_800, -16, -32);
        assertThrows(IllegalArgumentException.class,
                () -> store.create(revision, -1_000_000, -1_000_000, 1_000_000, 1_000_000));
        assertThrows(IllegalArgumentException.class, () -> store.create(EARTH_MAP, -100, -100, 100, 100));
        CelestialKey moon = new CelestialKey("voidcraft", "sol/luna");
        PlanetBinding collision = new PlanetBinding(moon, 1, OVERWORLD, 10_000, 0, 0, 0);
        assertThrows(IllegalArgumentException.class,
                () -> store.create(collision, -1_000_000, -1_000_000, 1_000_000, 1_000_000));
        assertArrayEquals(original, Files.readAllBytes(directory.resolve("bindings.dat")));
        PlanetBinding separate = new PlanetBinding(moon, 1, new DimensionKey("voidcraft", "luna"), 10_000, 0, 0, 0);
        assertEquals(separate, store.create(separate, -1_000_000, -1_000_000, 1_000_000, 1_000_000));
        assertEquals(2, store().bindings().size());
    }

    @Test
    void corruptOrUnreadableBindingsAreNeverTreatedAsEmpty() throws Exception {
        byte[] corrupt = {1, 3, 9};
        Files.write(directory.resolve("bindings.dat"), corrupt);
        assertThrows(IllegalArgumentException.class, this::store);
        assertArrayEquals(corrupt, Files.readAllBytes(directory.resolve("bindings.dat")));
    }

    @Test
    void staleBindingStoreCannotEraseAPreviouslyAcknowledgedMap() throws Exception {
        PlanetBindingStore stale = store();
        PlanetBindingStore current = store();
        current.create(EARTH_MAP, -1_000_000, -1_000_000, 1_000_000, 1_000_000);
        byte[] original = Files.readAllBytes(directory.resolve("bindings.dat"));
        PlanetBinding moon = new PlanetBinding(new CelestialKey("voidcraft", "sol/luna"), 1,
                new DimensionKey("voidcraft", "luna"), 10_000, 0, 0, 0);
        assertThrows(IllegalStateException.class,
                () -> stale.create(moon, -1_000_000, -1_000_000, 1_000_000, 1_000_000));
        assertArrayEquals(original, Files.readAllBytes(directory.resolve("bindings.dat")));
    }
}
