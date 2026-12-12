package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class DroneFleetForecastTest {
    @Test
    void restoredFleetPassesEveryFittedSiteBeforeMovementAndThroughoutARealRepair() {
        List<DroneBaySite> sites = List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0),
                DroneRig.bay(2, ComponentGrade.LIGHT, 12), DroneRig.bay(3, ComponentGrade.LIGHT, 24));
        int[] calls = {0};
        DroneBayDoorPort port = new DroneBayDoorPort() {
            @Override
            public boolean open(ShipKey ship, DroneBaySite bay) {
                return true;
            }

            @Override
            public void close(ShipKey ship, DroneBaySite bay) { }

            @Override
            public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay) {
                throw new AssertionError("the real controller must supply the complete fitted context");
            }

            @Override
            public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay, List<DroneBaySite> fitted) {
                assertEquals(sites, fitted, "uncommissioned peer bays also have real gas reservoirs");
                calls[0]++;
                return OptionalInt.of(0);
            }
        };
        DroneRig rig = new DroneRig(port);
        rig.fit(sites, 64);
        var drone = rig.drones.commission(SHIP.ship(), sites.get(0).id(), ComponentGrade.LIGHT, "RESTORED", true);
        rig.drones.install(rig.drones.snapshot(SHIP.ship()).orElseThrow());
        rig.stockLocker(PLATING, 1);
        rig.destroy(PLATING, new BlockCell(6, 0, 14));
        rig.runUntil(() -> rig.drones.drone(drone).orElseThrow().state() == DroneState.TRANSIT, 300);
        int afterLaunch = calls[0];
        assertTrue(afterLaunch > 0);
        rig.drones.consoleReport(SHIP.ship()).orElseThrow();
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && rig.drones.drone(drone).orElseThrow().state() == DroneState.DOCKED_IDLE, 2000);
        assertTrue(calls[0] > afterLaunch, "airborne estimates must use the same fitted context as admission");
        assertTrue(rig.repairs.tasks(SHIP).isEmpty());
        assertEquals(sites.get(0).dockPosition(), rig.drones.drone(drone).orElseThrow().pose());
        assertEquals(0, rig.drones.holdCount(drone, PLATING));
        assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void legacySingleBayForecastProvidersKeepTheirExistingContract() {
        DroneBaySite bay = DroneRig.bay(1, ComponentGrade.LIGHT, 0);
        DroneBayDoorPort port = new DroneBayDoorPort() {
            @Override
            public boolean open(ShipKey ship, DroneBaySite site) { return true; }

            @Override
            public void close(ShipKey ship, DroneBaySite site) { }

            @Override
            public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite site) { return OptionalInt.of(73); }
        };
        assertEquals(73, port.recoveryDelayTicks(SHIP.ship(), bay, List.of(bay)).orElseThrow());
        assertEquals(0, DroneBayDoorPort.APERTURE.recoveryDelayTicks(SHIP.ship(), bay, List.of(bay)).orElseThrow());
    }
}
