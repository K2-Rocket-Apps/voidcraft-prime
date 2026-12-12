package dev.voidcraft.persistence.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.drone.DroneAirspace;
import dev.voidcraft.domain.drone.DroneBayDoorPort;
import dev.voidcraft.domain.drone.DroneFleetBattleLock;
import dev.voidcraft.domain.drone.DroneNavigator;
import dev.voidcraft.domain.drone.DronePowerPort;
import dev.voidcraft.domain.drone.DroneRepairBoard;
import dev.voidcraft.domain.drone.DroneTaskTiers;
import dev.voidcraft.domain.drone.DroneThreatPort;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.drone.RepairDroneTuning;
import dev.voidcraft.domain.drone.ShipCargoPort;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DroneFleetPersisterTest {

    private static RepairDroneSystem drones() {
        DroneAirspace open = (ship, box, now) -> new DroneAirspace.Box() {
            @Override
            public long revision() {
                return 1L;
            }

            @Override
            public DroneAirspace.Passage passage(dev.voidcraft.model.space.BlockCell cell) {
                return DroneAirspace.Passage.OPEN;
            }
        };
        RepairSystem[] none = new RepairSystem[1];
        return new RepairDroneSystem(RepairDroneTuning.defaults(), DroneRepairBoard.late(() -> none[0]),
                new DroneTaskTiers(key -> Optional.empty()), new DroneNavigator(open), DronePowerPort.NONE,
                ShipCargoPort.NONE, DroneThreatPort.NONE, DroneBayDoorPort.APERTURE,
                new DroneFleetBattleLock(new MatchSideRegistry()));
    }

    private static final class MemoryStore implements DroneFleetStore {
        final Map<ShipKey, byte[]> files = new LinkedHashMap<>();
        final List<String> log = new ArrayList<>();
        final DroneFleetCodec codec = new DroneFleetCodec();

        @Override
        public List<StoredFleet> loadAll() {
            List<StoredFleet> out = new ArrayList<>();
            files.forEach((ship, bytes) -> out.add(StoredFleet.loaded("fleet-" + ship.value(), codec.decode(bytes))));
            out.add(StoredFleet.unreadable("fleet-bad", new CorruptDroneFleetDataException("bad")));
            return out;
        }

        @Override
        public void save(DroneFleetSnapshot snapshot) {
            log.add("save " + snapshot.ship().value());
            files.put(snapshot.ship(), codec.encode(snapshot));
        }

        @Override
        public void delete(ShipKey ship) {
            log.add("delete " + ship.value());
            files.remove(ship);
        }
    }

    @Test
    void unreadableFirstSpawnRecordPreventsAFreshGrant(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var damaged = dir.resolve("fleet-41.dat");
        byte[] original = {1, 2, 3};
        java.nio.file.Files.write(damaged, original);
        var system = drones();
        var saves = new DroneFleetPersister(new FileDroneFleetStore(dir, new DroneFleetCodec()));
        List<String> errors = new ArrayList<>();
        assertEquals(0, saves.loadAll(system, (file, why) -> errors.add(file)));
        assertEquals(List.of("fleet-41.dat"), errors);
        org.junit.jupiter.api.Assertions.assertFalse(system.fitHistoryAvailable(new ShipKey(41)));
        assertTrue(system.fitHistoryAvailable(new ShipKey(42)));
        assertEquals(0, saves.saveDirty(system));
        org.junit.jupiter.api.Assertions.assertArrayEquals(original, java.nio.file.Files.readAllBytes(damaged));
    }

    @Test
    @DisplayName("load installs every readable fleet whole and reports the unreadable; save writes only changes")
    void loadAndSave() {
        MemoryStore store = new MemoryStore();
        store.save(DroneFleetCodecTest.sample());
        store.log.clear();
        RepairDroneSystem system = drones();
        List<String> unreadable = new ArrayList<>();
        DroneFleetPersister persister = new DroneFleetPersister(store);

        assertEquals(1, persister.loadAll(system, (file, failure) -> unreadable.add(file)));
        assertEquals(List.of("fleet-bad"), unreadable);
        assertTrue(system.fitted(new ShipKey(41L)), "a loaded fleet counts as fitted, so first-spawn skips it");
        DroneFleetSnapshot installed = system.snapshot(new ShipKey(41L)).orElseThrow();
        assertEquals(DroneFleetCodecTest.sample().locker(), installed.locker());
        assertEquals(List.of(DroneFleetCodecTest.m("hull_plating", 4)), installed.drones().get(0).hold(),
                "a flying drone's escrow went back to its hold, once");
        assertEquals(0, persister.saveDirty(system), "an untouched install has nothing new to write");
        assertEquals(List.of(), store.log);
    }
}
