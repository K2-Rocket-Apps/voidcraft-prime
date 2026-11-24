package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Integration coverage for contention between independent missions, beyond reservation geometry alone. */
class DroneTrafficLifecycleTest {
    @Test
    void opposingCapitalMissionsYieldWithoutOverlapAndBothRepairThenRedock() {
        DroneRig rig = new DroneRig();
        var leftBay = DroneRig.bay(1, ComponentGrade.CAPITAL, -6);
        var rightBay = DroneRig.bay(2, ComponentGrade.CAPITAL, 6);
        rig.fit(List.of(leftBay, rightBay), 128);
        DroneId left = rig.drones.commission(SHIP.ship(), leftBay.id(), ComponentGrade.CAPITAL, "LEFT", true);
        DroneId right = rig.drones.commission(SHIP.ship(), rightBay.id(), ComponentGrade.CAPITAL, "RIGHT", true);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.stockLocker(PLATING, 4);
        var leftTask = rig.destroy(PLATING, new BlockCell(12, 0, 6));
        var rightTask = rig.destroy(PLATING, new BlockCell(-12, 0, 6));
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(left, leftTask.id())).isEmpty());
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(right, rightTask.id())).isEmpty());
        boolean waitedForTraffic = false;
        for (int tick = 0; tick < 2_000; tick++) {
            rig.step();
            DroneView a = rig.drones.drone(left).orElseThrow();
            DroneView b = rig.drones.drone(right).orElseThrow();
            assertSeparated(a, b);
            waitedForTraffic |= rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().stream()
                    .anyMatch(unit -> unit.navigation().status() == DroneNavigationStatus.WAITING_TRAFFIC);
            if (rig.drones.repairsCompleted() == 2 && a.state().docked() && b.state().docked()) {
                assertTrue(waitedForTraffic, "the missions must actually exercise the contested corridor");
                assertEquals(2, rig.drones.lockerCount(SHIP.ship(), PLATING));
                assertEquals(0, rig.drones.holdCount(left, PLATING));
                assertEquals(0, rig.drones.holdCount(right, PLATING));
                return;
            }
        }
        throw new AssertionError("both opposing capital missions must repair and redock within 2,000 ticks: "
                + rig.drones.consoleReport(SHIP.ship()).orElseThrow().units());
    }

    private static void assertSeparated(DroneView a, DroneView b) {
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        double dx = a.pose().x() - b.pose().x(), dz = a.pose().z() - b.pose().z();
        boolean verticallyApart = a.pose().y() + body.above() <= b.pose().y() - body.below()
                || b.pose().y() + body.above() <= a.pose().y() - body.below();
        assertTrue(verticallyApart || dx * dx + dz * dz >= 4 * body.radius() * body.radius(),
                () -> "capital bodies intersect at " + a.pose() + " and " + b.pose());
    }
}
