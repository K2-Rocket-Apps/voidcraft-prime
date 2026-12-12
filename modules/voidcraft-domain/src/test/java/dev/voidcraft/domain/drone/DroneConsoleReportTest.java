package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class DroneConsoleReportTest {
    @Test
    void storesFollowMaterialFromLockerToHoldToRepairEscrowAndCommit() {
        var rig = new DroneRig();
        var ship = DroneRig.SHIP.ship();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.CAPITAL, 0)), 64);
        var id = rig.drones.commission(ship, new DroneBayId(1), ComponentGrade.CAPITAL, "Bastion 1", true);
        rig.drones.command(ship, new DroneCommand.SetAuto(false));
        rig.stockLocker(DroneRig.CAPITAL_ARMOR, 3);
        var task = rig.destroy(DroneRig.CAPITAL_ARMOR, new BlockCell(8, 0, 6));
        var first = rig.drones.consoleReport(ship).orElseThrow();
        assertEquals(List.of(new RepairMaterial(DroneRig.CAPITAL_ARMOR, 3)), first.locker());
        assertEquals(task.id(), first.tasks().get(0).id());
        assertEquals(225, first.units().get(0).returnMarginSeconds());
        assertTrue(rig.drones.command(ship, new DroneCommand.AssignTask(id, task.id())).isEmpty());
        var launched = rig.drones.consoleReport(ship).orElseThrow();
        assertEquals(task.recipe().materials(), launched.units().get(0).cargo());
        assertTrue(launched.units().get(0).reserved().isEmpty());
        rig.runUntil(() -> rig.drones.drone(id).orElseThrow().state() == DroneState.REPAIRING, 450);
        DroneConsoleReport working = rig.drones.consoleReport(ship).orElseThrow();
        assertTrue(working.tasks().get(0).assigned());
        assertTrue(working.units().get(0).cargo().isEmpty());
        assertEquals(task.recipe().materials(), working.units().get(0).reserved());
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 450);
        var finished = rig.drones.consoleReport(ship).orElseThrow();
        assertTrue(finished.tasks().isEmpty());
        assertTrue(finished.units().get(0).reserved().isEmpty());
        assertEquals(2, finished.locker().get(0).count());
    }
}
