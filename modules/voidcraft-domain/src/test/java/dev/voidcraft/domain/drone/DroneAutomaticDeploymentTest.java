package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.CONDUIT;
import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Automatic dispatch must make progress through the real repair actor and material escrow. */
class DroneAutomaticDeploymentTest {

    @Test
    void aDamagedBayReleasesItsTaskForAHealthyBayWithoutManualDispatch() {
        FailingBay doors = new FailingBay(DroneFaultCode.BAY_DAMAGED);
        DroneRig rig = new DroneRig(doors);
        List<DroneId> fleet = fit(rig);
        rig.stockLocker(PLATING, 4);
        BlockCell hole = new BlockCell(-8, 0, 6);
        var task = rig.destroy(PLATING, hole);

        rig.step();
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
        rig.runUntil(() -> viewTask(rig, fleet.get(1)).equals(Optional.of(task.id())), 200);
        assertTrue(viewTask(rig, fleet.get(0)).isEmpty());
        assertEquals(Optional.of(DroneFaultCode.BAY_DAMAGED),
                rig.drones.drone(fleet.get(0)).orElseThrow().fault());
        assertEquals(2, rig.drones.launches(), "the failed bay cannot immediately steal the released task");

        rig.runUntil(() -> rig.blocks.cells.containsKey(hole), 600);
        assertEquals(PLATING, rig.blocks.cells.get(hole));
        rig.runUntil(() -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .allMatch(drone -> drone.state().docked() && drone.task().isEmpty()), 1200);
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING), "only the successful repair spent material");
    }

    @Test
    void aPersistentPressureInterlockCannotKeepARepairAssignedForever() {
        FailingBay doors = new FailingBay(DroneFaultCode.BAY_INTERLOCK);
        DroneRig rig = new DroneRig(doors);
        List<DroneId> fleet = fit(rig);
        rig.stockLocker(PLATING, 2);
        var task = rig.destroy(PLATING, new BlockCell(-8, 0, 6));
        rig.run(300);
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)),
                "normal pressure cycling keeps its assignment during the bounded wait");
        assertTrue(viewTask(rig, fleet.get(1)).isEmpty());

        rig.runUntil(() -> viewTask(rig, fleet.get(1)).equals(Optional.of(task.id())), 600);
        assertTrue(viewTask(rig, fleet.get(0)).isEmpty());
        assertEquals(0, doors.failedLaunchCompletions, "failover never bypasses the held hatch");
        assertTrue(doors.pumpRequests > 600, "repeated pump requests without gas moved do not renew the wait");
    }

    @Test
    void aSlowHealthyPumpRetainsItsTaskWhileGasActuallyMovesTowardThePressureTarget() {
        FailingBay doors = new FailingBay(DroneFaultCode.BAY_INTERLOCK);
        doors.gasToTransfer = 4_000;
        DroneRig rig = new DroneRig(doors);
        List<DroneId> fleet = fit(rig);
        rig.stockLocker(PLATING, 2);
        var task = rig.destroy(PLATING, new BlockCell(-8, 0, 6));

        rig.run(1_500);
        assertTrue(doors.gasToTransfer > 0 && doors.gasToTransfer < 2_000,
                "a large chamber can need more than the stall deadline even at its rated pump flow");
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
        assertTrue(viewTask(rig, fleet.get(1)).isEmpty());
        assertEquals(1, rig.drones.launches(), "pressure progress never launches a duplicate mission");

        rig.runUntil(() -> doors.gasToTransfer == 0, 700);
        doors.fault = null;
        rig.runUntil(() -> rig.drones.drone(fleet.get(0)).orElseThrow().state() == DroneState.TRANSIT, 40);
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
    }

    @Test
    void aTemporaryPressureInterlockKeepsTheOriginalAssignmentAndThenLaunches() {
        FailingBay doors = new FailingBay(DroneFaultCode.BAY_INTERLOCK);
        DroneRig rig = new DroneRig(doors);
        List<DroneId> fleet = fit(rig);
        rig.stockLocker(PLATING, 2);
        var task = rig.destroy(PLATING, new BlockCell(-8, 0, 6));
        rig.run(200);
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
        doors.fault = null;

        rig.runUntil(() -> rig.drones.drone(fleet.get(0)).orElseThrow().state() == DroneState.TRANSIT, 40);
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
        assertTrue(viewTask(rig, fleet.get(1)).isEmpty());
        assertEquals(1, rig.drones.launches());
    }

    @Test
    void aFailedLiftReturnsThroughTheMechanismWithoutTeleportingToItsCradle() {
        FailingBay doors = new FailingBay(DroneFaultCode.BAY_DAMAGED);
        doors.raiseOnce = true;
        DroneRig rig = new DroneRig(doors);
        List<DroneId> fleet = fit(rig);
        rig.stockLocker(PLATING, 4);
        var task = rig.destroy(PLATING, new BlockCell(-8, 0, 6));
        rig.runUntil(() -> rig.drones.drone(fleet.get(0)).orElseThrow().state() == DroneState.DOCKING, 200);
        var failed = rig.drones.drone(fleet.get(0)).orElseThrow();
        assertEquals(doors.raised, failed.pose());
        assertFalse(failed.pose().equals(DroneRig.bay(1, ComponentGrade.STANDARD, 0).dockPosition()));
        assertTrue(failed.task().isEmpty());
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(1)));
        assertTrue(rig.drones.holdCount(fleet.get(0), PLATING) > 0,
                "a raised drone keeps its hold until physically docked");

        rig.runUntil(() -> rig.drones.drone(fleet.get(0)).orElseThrow().state() == DroneState.DOCKED_IDLE, 100);
        assertTrue(doors.recoverySteps >= 4);
        assertEquals(0, rig.drones.holdCount(fleet.get(0), PLATING));
    }

    @Test
    void automaticDispatchWaitsForPhysicalCargoWithoutAFalseMissingMaterialCooldown() {
        DroneRig rig = new DroneRig();
        List<DroneId> fleet = fit(rig);
        rig.cargo.put(SHIP.ship(), PLATING, 2);
        BlockCell hole = new BlockCell(-8, 0, 6);
        var task = rig.destroy(PLATING, hole);

        rig.step();
        assertEquals(0, rig.drones.launches());
        assertTrue(rig.drones.drone(fleet.get(0)).orElseThrow().fault().isEmpty(),
                "a stocked carrier is waiting for its bounded transfer, not missing material");
        rig.step();
        assertEquals(Optional.of(task.id()), viewTask(rig, fleet.get(0)));
        assertEquals(1, rig.drones.launches());
        assertEquals(1, rig.cargo.count(SHIP.ship(), PLATING));

        rig.runUntil(() -> rig.blocks.cells.containsKey(hole), 600);
        assertEquals(PLATING, rig.blocks.cells.get(hole));
        assertEquals(1, rig.cargo.count(SHIP.ship(), PLATING), "only a real cargo withdrawal supplies the repair");
    }

    @Test
    void genuinelyMissingCargoStillRefusesAutomaticDeployment() {
        DroneRig rig = new DroneRig();
        List<DroneId> fleet = fit(rig);
        rig.destroy(PLATING, new BlockCell(-8, 0, 6));
        rig.run(80);
        assertEquals(0, rig.drones.launches());
        assertTrue(fleet.stream().allMatch(id -> viewTask(rig, id).isEmpty()));
        assertTrue(fleet.stream().anyMatch(id -> rig.drones.drone(id).orElseThrow().fault()
                .equals(Optional.of(DroneFaultCode.MATERIAL_MISSING))));
    }

    @Test
    void stalePositiveCargoCannotHoldTheOnlyDroneOrCreateFreeMaterials() {
        DroneRig rig = new DroneRig();
        DroneBaySite bay = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        rig.fit(List.of(bay), 128);
        DroneId drone = rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.STANDARD, "ONLY", true);
        rig.cargo.put(SHIP.ship(), PLATING, 2);
        rig.cargo.refusedWithdrawals.add(PLATING);
        rig.stockLocker(CONDUIT, 1);
        BlockCell blocked = new BlockCell(-8, 0, 6);
        BlockCell repairable = new BlockCell(8, 0, 6);
        rig.destroy(PLATING, blocked);
        var usable = rig.destroy(CONDUIT, repairable);
        rig.run(40);
        assertEquals(0, rig.drones.launches(), "the preferred hull task gets a normal transfer grace period");

        rig.runUntil(() -> viewTask(rig, drone).equals(Optional.of(usable.id())), 120);
        rig.runUntil(() -> rig.blocks.cells.containsKey(repairable), 600);
        assertEquals(CONDUIT, rig.blocks.cells.get(repairable));
        assertFalse(rig.blocks.cells.containsKey(blocked), "an advertised item is never spendable material");
        assertEquals(2, rig.cargo.count(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.holdCount(drone, PLATING));
    }

    private static List<DroneId> fit(DroneRig rig) {
        DroneBaySite first = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        DroneBaySite second = DroneRig.bay(2, ComponentGrade.STANDARD, 12);
        rig.fit(List.of(first, second), 128);
        return List.of(rig.drones.commission(SHIP.ship(), first.id(), ComponentGrade.STANDARD, "FIRST", true),
                rig.drones.commission(SHIP.ship(), second.id(), ComponentGrade.STANDARD, "SECOND", true));
    }

    private static Optional<dev.voidcraft.model.repair.RepairTaskId> viewTask(DroneRig rig, DroneId id) {
        return rig.drones.drone(id).orElseThrow().task();
    }

    private static final class FailingBay implements DroneBayDoorPort {
        DroneFaultCode fault;
        boolean raiseOnce;
        ModelPoint raised;
        int recoverySteps;
        int failedLaunchCompletions;
        int gasToTransfer;
        int pumpRequests;

        FailingBay(DroneFaultCode fault) {
            this.fault = fault;
        }

        @Override
        public Step move(ShipKey ship, DroneBaySite bay, Intent intent, ModelPoint position, TickStamp tick) {
            if (bay.id().value() == 1 && intent == Intent.LAUNCH) {
                if (raiseOnce) {
                    raiseOnce = false;
                    raised = new ModelPoint(position.x(), position.y() + 1, position.z());
                    return new Step(raised, false, null);
                }
                if (fault != null) {
                    int moved = 0;
                    if (fault == DroneFaultCode.BAY_INTERLOCK) {
                        pumpRequests++;
                        moved = Math.min(2, gasToTransfer);
                        gasToTransfer -= moved;
                    }
                    return new Step(position, false, fault, moved > 0);
                }
                failedLaunchCompletions++;
            }
            if (bay.id().value() == 1 && intent == Intent.RECOVER && raised != null) {
                recoverySteps++;
                ModelPoint dock = bay.dockPosition();
                ModelPoint step = new ModelPoint(dock.x(), Math.max(dock.y(), position.y() - .25), dock.z());
                return new Step(step, step.equals(dock), null);
            }
            return DroneBayDoorPort.super.move(ship, bay, intent, position, tick);
        }

        @Override
        public boolean open(ShipKey ship, DroneBaySite bay) {
            return true;
        }

        @Override
        public void close(ShipKey ship, DroneBaySite bay) {
        }
    }
}
