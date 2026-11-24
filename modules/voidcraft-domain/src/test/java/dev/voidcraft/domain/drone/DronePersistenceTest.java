package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Saving and loading a fleet never duplicates or loses an item, whatever the drones were doing. */
class DronePersistenceTest {

    private static int total(DroneFleetSnapshot fleet) {
        int sum = fleet.locker().stream().mapToInt(RepairMaterial::count).sum();
        for (DroneSnapshot d : fleet.drones()) {
            sum += d.hold().stream().mapToInt(RepairMaterial::count).sum();
            sum += d.escrow().stream().mapToInt(RepairMaterial::count).sum();
        }
        return sum;
    }

    @Test
    void malformedReplacementCannotEraseTheCurrentFleetOrInstallHalfADroneRoster() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        DroneId id = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "A", true);
        var saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        var duplicate = List.of(saved.drones().get(0), saved.drones().get(0));
        var malformed = new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), duplicate, saved.nextActionSequence());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> rig.drones.install(malformed));
        assertEquals(saved, rig.drones.snapshot(SHIP.ship()).orElseThrow());
        rig.drones.damage(id, 1);
        assertEquals(saved.drones().get(0).health() - 1, rig.drones.drone(id).orElseThrow().health());
    }

    @Test
    @DisplayName("a save mid-repair keeps the escrow once; loading puts it back in the hold and resumes from HOLDING")
    void midRepairRoundTrip() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0), DroneRig.bay(2, ComponentGrade.STANDARD, 3)), 236);
        DroneId a = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "A", true);
        rig.drones.commission(SHIP.ship(), new DroneBayId(2), ComponentGrade.STANDARD, "B", true);
        rig.stockLocker(PLATING, 20);
        rig.destroy(PLATING, new BlockCell(5, 0, 9));
        rig.runUntil(() -> rig.drones.drone(a).orElseThrow().state() == DroneState.REPAIRING, 400);

        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        assertEquals(20, total(saved), "locker + holds + escrow is the whole stock");
        DroneSnapshot flyer = saved.drones().stream().filter(d -> d.id().equals(a)).findFirst().orElseThrow();
        assertEquals(DroneState.HOLDING, flyer.state(), "in-flight work saves as a hold position, not a half-repair");
        assertEquals(1, flyer.escrow().stream().mapToInt(RepairMaterial::count).sum());

        DroneRig loaded = new DroneRig();
        loaded.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0), DroneRig.bay(2, ComponentGrade.STANDARD, 3)),
                236);
        loaded.drones.install(saved);
        DroneFleetSnapshot again = loaded.drones.snapshot(SHIP.ship()).orElseThrow();
        assertEquals(20, total(again));
        assertTrue(again.drones().stream().allMatch(d -> d.escrow().isEmpty()), "escrow went back to the hold");
        assertEquals(saved.drones().size(), again.drones().size());
        assertEquals(saved.behavior(), again.behavior());
        loaded.drones.install(again);
        assertEquals(20, total(loaded.drones.snapshot(SHIP.ship()).orElseThrow()),
                "a second install duplicates nothing");
    }

    @Test
    @DisplayName("a mid-service save normalises to the cradle and keeps the servicing bill exactly once")
    void dockedStatesNormalise() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        DroneId a = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "A", true);
        rig.stockLocker(PLATING, 4);
        rig.stockLocker(DroneRig.PARTS, 4);
        rig.drones.damage(a, 35);
        rig.drones.command(SHIP.ship(), new dev.voidcraft.model.drone.DroneCommand.Service(a));
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        assertEquals(DroneState.DOCKED_CHARGING, saved.drones().get(0).state());
        assertEquals(8, total(saved), "the servicing bill is saved as escrow, not lost");
        DroneRig loaded = new DroneRig();
        loaded.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        loaded.drones.install(saved);
        assertEquals(4, loaded.drones.lockerCount(SHIP.ship(), DroneRig.PARTS), "a docked drone's bill returns");
        assertEquals(0, loaded.drones.holdCount(a, DroneRig.PARTS));
    }

    @Test
    @DisplayName("only changed fleets are written, and an acknowledged save is not written again")
    void dirtyTracking() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "A", true);
        List<DroneFleetSnapshot> first = rig.drones.snapshotDirty();
        assertEquals(1, first.size());
        rig.drones.acknowledge(first);
        rig.run(20);
        assertEquals(List.of(), rig.drones.snapshotDirty(), "an idle charged fleet has nothing to save");
    }
}
