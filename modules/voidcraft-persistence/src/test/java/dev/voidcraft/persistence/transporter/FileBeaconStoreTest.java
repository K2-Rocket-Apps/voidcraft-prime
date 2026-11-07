package dev.voidcraft.persistence.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.transporter.TransportBeacons;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The transport beacons on disk (plan section 5.9, ADR-0152 Amendment 23). */
class FileBeaconStoreTest {

    @TempDir
    Path directory;

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    @DisplayName("world beacons and ship cells survive a save and a load; no file is no beacons")
    void roundTrip() throws Exception {
        FileBeaconStore store = new FileBeaconStore(directory);
        assertTrue(store.load().world().isEmpty());
        assertTrue(store.load().shipCells().isEmpty());
        List<TransportBeacons.SavedWorldBeacon> world = List.of(
                new TransportBeacons.SavedWorldBeacon(new UUID(1, 2), SPACE, new BlockCell(-30, 64, 12_000),
                        Optional.of(new ShipKey(7)), new UUID(3, 4), 1_234_567),
                new TransportBeacons.SavedWorldBeacon(new UUID(5, 6), new DimensionKey("minecraft", "overworld"),
                        new BlockCell(0, -60, 0), Optional.empty(), new UUID(7, 8), 0));
        Map<UUID, Long> cells = Map.of(new UUID(9, 9), 999L, new UUID(9, 10), 4_000_000L);
        store.save(world, cells);
        FileBeaconStore.Saved saved = store.load();
        assertEquals(world, saved.world());
        assertEquals(cells, saved.shipCells());
        assertFalse(Files.exists(directory.resolve("beacons.dat.tmp")), "the temporary file was moved over");
    }

    @Test
    @DisplayName("a file this version cannot read is set aside and the beacons start empty")
    void unreadable() throws Exception {
        Files.writeString(directory.resolve("beacons.dat"), "voidcraft-beacons 1\nW nonsense\n",
                StandardCharsets.UTF_8);
        FileBeaconStore store = new FileBeaconStore(directory);
        assertTrue(store.load().world().isEmpty());
        assertTrue(Files.exists(directory.resolve("beacons.dat.unreadable")));
        assertFalse(Files.exists(directory.resolve("beacons.dat")));
        Files.writeString(directory.resolve("beacons.dat"), "voidcraft-beacons 2\n", StandardCharsets.UTF_8);
        assertTrue(store.load().shipCells().isEmpty(), "a newer version is not read either");
        assertTrue(Files.exists(directory.resolve("beacons.dat.unreadable")));
    }
}
