package dev.voidcraft.persistence.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ownership.CrewPolicy;
import dev.voidcraft.domain.ownership.OwnershipBook.ShipOwnership;
import dev.voidcraft.domain.ownership.ShipOrigin;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Ownership files are one per ship, quarantined when unreadable, and pruned to the live set. */
class FileOwnershipStoreTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("a saved row loads, a corrupt file is set aside, and retain drops a ship that is gone")
    void files() throws Exception {
        FileOwnershipStore store = new FileOwnershipStore(directory);
        ShipOwnership kept = row(4);
        ShipOwnership gone = row(9);
        store.save(kept);
        store.save(gone);
        Files.writeString(directory.resolve("ship-3.dat"), "not a row\n");
        List<ShipOwnership> loaded = store.loadAll();
        assertEquals(2, loaded.size());
        assertTrue(Files.exists(directory.resolve("ship-3.dat.unreadable")));
        store.retain(Set.of(4L));
        assertTrue(Files.exists(directory.resolve("ship-4.dat")));
        assertTrue(Files.notExists(directory.resolve("ship-9.dat")));
    }

    private static ShipOwnership row(long id) {
        return new ShipOwnership(new ShipKey(id), id + 10, ShipOrigin.UNKNOWN, null, Map.of(), CrewPolicy.defaults(),
                List.of(), null, 0, 0, 1, false, false, List.of());
    }
}
