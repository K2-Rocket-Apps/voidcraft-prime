package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.CAPITAL_ARMOR;
import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneClass;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec sections 5.2, 10 and 12: damage to task, auto launch, a real RepairSystem commit, supply drain, redock. */
class DroneRepairLifecycleTest {

    @Test
    @DisplayName("capital armour damage: a CAPITAL drone launches, rebuilds it with capital armour, and redocks")
    void autoRepairEndToEnd() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.CAPITAL, 0)), 512);
        DroneId drone = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.CAPITAL, "BASTION-1",
                true);
        rig.drones.stock(SHIP.ship(), CAPITAL_ARMOR, 4);
        rig.drones.stock(SHIP.ship(), PLATING, 10);
        BlockCell hole = new BlockCell(8, 0, 6);
        RepairTask task = rig.destroy(CAPITAL_ARMOR, hole);

        rig.step();
        assertEquals(DroneState.POWERING_UP, view(rig, drone).state());
        assertEquals(1, rig.drones.launches());
        assertEquals(task.id(), view(rig, drone).task().orElseThrow());
        assertTrue(rig.drones.holdCount(drone, CAPITAL_ARMOR) >= 1, "the hold carries the task's own material");
        assertEquals(0, rig.drones.holdCount(drone, PLATING), "plating is never loaded for capital armour");

        rig.runUntil(() -> view(rig, drone).state() == DroneState.REPAIRING, 400);
        rig.runUntil(() -> rig.blocks.cells.containsKey(hole), 400);
        assertEquals(CAPITAL_ARMOR, rig.blocks.cells.get(hole), "the server restored the exact destroyed block");
        assertTrue(rig.repairs.tasks(SHIP).isEmpty());
        rig.step();
        assertEquals(1, rig.drones.repairsCompleted(), "the drone reads the committed result on its next tick");

        rig.runUntil(() -> view(rig, drone).state().docked() && view(rig, drone).state() != DroneState.CLAMPED,
                1200);
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), CAPITAL_ARMOR), "exactly one capital armour was spent");
        assertEquals(10, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, view(rig, drone).held(), "the hold was unloaded into the locker on docking");
        assertTrue(view(rig, drone).batteryPercent() < 100, "the flight spent battery");
        assertTrue(rig.playerPortCalls.isEmpty(), "a drone is never judged by the player port");
        assertTrue(!rig.shipRuleCalls.isEmpty(), "but always by the ship rule behind the drone rules");

        rig.runUntil(() -> view(rig, drone).state() == DroneState.DOCKED_IDLE,
                DroneClass.of(ComponentGrade.CAPITAL).rechargeTicks() + 1);
        assertEquals(100, view(rig, drone).batteryPercent());
    }

    private static DroneView view(DroneRig rig, DroneId drone) {
        return rig.drones.drone(drone).orElseThrow();
    }
}
