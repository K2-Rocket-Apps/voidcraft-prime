package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** An independently reproduced late refusal, after the fleet's work check and before repair authority runs. */
class DroneLateWorkClearanceTest {
    @Test
    void geometryLostBetweenFleetAndRepairPhasesRefundsOnceAndKeepsThePaidMission() {
        DroneRig rig = new DroneRig();
        var bay = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        rig.fit(List.of(bay), 128);
        rig.stockLocker(PLATING, 2);
        DroneId id = rig.drones.commission(SHIP.ship(), new DroneBayId(1),
                ComponentGrade.STANDARD, "LATE-CLEARANCE", true);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> rig.drones.drone(id).orElseThrow().state() == DroneState.REPAIRING, 500);

        // Every phase receives the same stamp, and every subsequent iteration increments it exactly once.
        long tick = rig.now().tick() + 1;
        TickStamp late = new TickStamp(tick);
        rig.drones.tick(late);
        BlockCell centre = rig.drones.drone(id).orElseThrow().pose().containingCell();
        for (int x = -4; x <= 4; x++) {
            for (int y = -4; y <= 4; y++) {
                for (int z = -4; z <= 4; z++) {
                    rig.airspace.unknown.add(centre.offset(x, y, z));
                }
            }
        }
        rig.airspace.revision++; // The production collision/residency invalidation changes this generation.
        rig.repairs.advance(late);
        rig.repairs.commit(late);
        assertTrue(rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().get(0).escrow().isEmpty());
        assertEquals(1, rig.drones.holdCount(id, PLATING), "a late refusal refunds the actual escrow once");

        for (int i = 0; i < 20; i++) {
            advance(rig, ++tick);
        }
        var held = rig.drones.drone(id).orElseThrow();
        assertEquals(Optional.of(task.id()), held.task());
        assertEquals(DroneState.SCANNING, held.state());
        var report = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().get(0);
        assertEquals(DroneNavigationStatus.WAITING_AIRSPACE, report.navigation().status());
        assertEquals(1, rig.drones.holdCount(id, PLATING));
        assertEquals(0, rig.drones.repairsCompleted());

        rig.airspace.unknown.clear();
        rig.airspace.revision++;
        for (int i = 0; i < 1600; i++) {
            advance(rig, ++tick);
            var returned = rig.drones.drone(id).orElseThrow();
            if (rig.drones.repairsCompleted() == 1 && (returned.state() == DroneState.DOCKED_IDLE
                    || returned.state() == DroneState.DOCKED_CHARGING)) {
                assertEquals(bay.dockPosition(), returned.pose());
                assertEquals(1, rig.drones.launches(), "the interrupted action must not create a new mission");
                assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
                assertEquals(0, rig.drones.holdCount(id, PLATING));
                return;
            }
        }
        throw new AssertionError("the retained task did not repair and physically redock after geometry recovered");
    }

    private static void advance(DroneRig rig, long tick) {
        TickStamp now = new TickStamp(tick);
        rig.drones.tick(now);
        rig.repairs.advance(now);
        rig.repairs.commit(now);
    }
}
