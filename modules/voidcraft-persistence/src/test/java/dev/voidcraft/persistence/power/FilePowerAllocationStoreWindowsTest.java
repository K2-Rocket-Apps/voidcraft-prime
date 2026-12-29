package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A save stages, forces, moves, then forces the directory where the platform allows it. Windows refuses to open a
 * directory as a channel ({@link AccessDeniedException}); its rename is already durable, so the save still lands.
 */
class FilePowerAllocationStoreWindowsTest {

    private static final ShipKey SHIP = new ShipKey(3L);

    @Test
    void onLinuxTheDirectoryIsForcedAfterTheMove(@TempDir Path directory) {
        List<Path> forced = new ArrayList<>();
        FilePowerAllocationStore store = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec(),
                dir -> {
                    assertTrue(Files.exists(dir.resolve("ship-3.dat")), "forced after the move");
                    forced.add(dir);
                });
        store.save(state(500));
        assertEquals(List.of(directory.toAbsolutePath().normalize()), forced);
        assertEquals(state(500), store.load(SHIP).orElseThrow());
    }

    @Test
    void onWindowsARefusedDirectoryForceStillSaves(@TempDir Path directory) throws Exception {
        FilePowerAllocationStore store = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec(),
                dir -> {
                    throw new AccessDeniedException(dir.toString());
                });
        store.save(state(500));
        store.save(state(700));
        assertEquals(state(700), store.load(SHIP).orElseThrow());
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count(), "no staging file is left");
        }
        assertEquals(1, store.loadAll().size());
    }

    private static PowerAllocationPersistState state(int stored) {
        return new PowerAllocationPersistState(SHIP, Map.of(new PowerNodeId(9L), stored), Map.of());
    }
}
