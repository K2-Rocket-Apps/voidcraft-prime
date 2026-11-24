package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Real scheduler, navigator, repair escrow and authoritative commit exercise complete missions. */
class DroneNavigationLifecycleTest {
    private static DroneId fit(DroneRig rig) {
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.STANDARD, 0)), 128);
        rig.stockLocker(PLATING, 2);
        return rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.STANDARD, "NAV-1", true);
    }

    private static DroneView view(DroneRig rig, DroneId id) {
        return rig.drones.drone(id).orElseThrow();
    }

    private static DroneConsoleReport.Unit report(DroneRig rig, DroneId id) {
        return rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().stream()
                .filter(unit -> unit.drone().id().equals(id)).findFirst().orElseThrow();
    }

    private static void fog(DroneRig rig, ModelPoint pose, int radius) {
        BlockCell cell = new BlockCell((int) Math.floor(pose.x()), (int) Math.floor(pose.y()),
                (int) Math.floor(pose.z()));
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    rig.airspace.unknown.add(cell.offset(x, y, z));
                }
            }
        }
    }

    private static void redock(DroneRig rig, DroneId id) {
        rig.runUntil(() -> view(rig, id).state() == DroneState.DOCKED_CHARGING
                || view(rig, id).state() == DroneState.DOCKED_IDLE, 1600);
    }

    @Test
    void unavailableFlightGeometryRetainsJobThenRepairsAndActuallyRedocks() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.TRANSIT, 120);
        ModelPoint held = view(rig, id).pose();
        fog(rig, held, 4);
        rig.run(70);
        assertEquals(DroneState.TRANSIT, view(rig, id).state());
        assertEquals(Optional.of(task.id()), view(rig, id).task());
        assertEquals(held, view(rig, id).pose());
        assertTrue(view(rig, id).fault().isEmpty(), "a transient wait is not an unreachable fault");
        assertEquals(DroneNavigationStatus.WAITING_AIRSPACE, report(rig, id).navigation().status());
        rig.airspace.unknown.clear();
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 800);
        redock(rig, id);
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(1, rig.drones.launches());
        assertEquals(0, rig.drones.holdCount(id, PLATING));
    }

    @Test
    void obstacleAppearingOnRouteReplansTheSameAssignmentWithoutEarlyReturn() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.TRANSIT, 120);
        ModelPoint pose = view(rig, id).pose();
        ModelPoint obstructed = report(rig, id).navigation().route().stream()
                .filter(point -> point.minus(pose).length() >= 4).findFirst().orElseThrow();
        rig.airspace.block(new BlockCell((int) Math.floor(obstructed.x()), (int) Math.floor(obstructed.y()),
                (int) Math.floor(obstructed.z())));
        rig.runUntil(() -> report(rig, id).navigation().replans() > 0, 100);
        assertEquals(Optional.of(task.id()), view(rig, id).task());
        assertEquals(DroneState.TRANSIT, view(rig, id).state());
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 1000);
        redock(rig, id);
        assertEquals(1, rig.drones.launches());
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void oneUnknownTaskDoesNotKeepAnotherBayFromRepairing() {
        DroneRig rig = new DroneRig();
        var a = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        var b = DroneRig.bay(2, ComponentGrade.STANDARD, 40);
        rig.fit(List.of(a, b), 128);
        DroneId first = rig.drones.commission(SHIP.ship(), a.id(), ComponentGrade.STANDARD, "WAIT", true);
        DroneId second = rig.drones.commission(SHIP.ship(), b.id(), ComponentGrade.STANDARD, "WORK", true);
        rig.stockLocker(PLATING, 2);
        BlockCell hidden = new BlockCell(8, 0, 8), ready = new BlockCell(48, 0, 8);
        rig.destroy(PLATING, hidden);
        rig.destroy(PLATING, ready);
        fog(rig, hidden.centreInModel(), 5);
        rig.runUntil(() -> rig.blocks.cells.containsKey(ready), 500);
        assertFalse(rig.blocks.cells.containsKey(hidden));
        assertEquals(0, view(rig, first).held());
        assertTrue(view(rig, first).state().docked());
        assertTrue(view(rig, second).state().away());
        assertEquals(1, rig.drones.launches());
    }

    @Test
    void oneBlockedDepartureDoesNotBlacklistTheTaskForOtherBays() {
        DroneRig rig = new DroneRig();
        var a = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        var b = DroneRig.bay(2, ComponentGrade.STANDARD, 24);
        rig.fit(List.of(a, b), 128);
        DroneId blocked = rig.drones.commission(SHIP.ship(), a.id(), ComponentGrade.STANDARD, "BLOCKED", true);
        DroneId ready = rig.drones.commission(SHIP.ship(), b.id(), ComponentGrade.STANDARD, "READY", true);
        rig.stockLocker(PLATING, 2);
        var task = rig.destroy(PLATING, new BlockCell(4, 0, 8));
        rig.airspace.block(a.mouth());
        rig.runUntil(() -> view(rig, ready).task().equals(Optional.of(task.id())), 100);
        assertTrue(view(rig, blocked).state().docked());
        assertEquals(Optional.of(DroneFaultCode.NAVIGATION_START_BLOCKED), view(rig, blocked).fault());
        assertEquals(1, rig.drones.launches());
    }

    @Test
    void boundedUnknownWaitReturnsCargoWithoutConsumingOrLosingTheRepair() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.TRANSIT, 120);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        fog(rig, view(rig, id).pose(), 4);
        rig.runUntil(() -> view(rig, id).state().homebound(), 650);
        assertTrue(view(rig, id).task().isEmpty());
        assertEquals(Optional.of(DroneFaultCode.NAVIGATION_TIMEOUT), view(rig, id).fault());
        assertEquals(0, rig.drones.repairsCompleted());
        assertTrue(rig.repairs.tasks(SHIP).stream().anyMatch(open -> open.id().equals(task.id())));
        rig.airspace.unknown.clear();
        redock(rig, id);
        assertEquals(2, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertTrue(view(rig, id).batteryPercent() > 0);
    }

    @Test
    void carrierObstructionUsesCompensatedPoseBeforeFlightWithoutReleasingTheJob() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.TRANSIT
                && view(rig, id).pose().x() > 4, 200);
        ModelPoint before = view(rig, id).pose();
        ModelPoint safe = new ModelPoint(before.x() - 10, before.y(), before.z());
        rig.airspace.carrierStep = Optional.of(new DroneAirspace.PoseStep(safe, DroneAirspace.Passage.BLOCKED));
        rig.step();
        assertEquals(safe, view(rig, id).pose());
        assertEquals(Optional.of(task.id()), view(rig, id).task());
        assertEquals(DroneState.TRANSIT, view(rig, id).state());
        rig.airspace.carrierStep = Optional.empty();
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 1000);
        redock(rig, id);
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void reservationsProtectCrossingCapitalBodiesAndLimpHang() {
        var capital = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        var limp = DroneAirframeBounds.of(ComponentGrade.CAPITAL, true);
        assertTrue(DroneTraffic.conflicts(new ModelPoint(-5, 0, 0), new ModelPoint(5, 0, 0), capital,
                new ModelPoint(0, 0, -5), new ModelPoint(0, 0, 5), capital));
        assertFalse(DroneTraffic.conflicts(new ModelPoint(-5, 4, 0), new ModelPoint(5, 4, 0), capital,
                new ModelPoint(0, 0, -5), new ModelPoint(0, 0, 5), capital));
        assertFalse(DroneTraffic.conflicts(new ModelPoint(0, 2.4, 0), new ModelPoint(1, 2.4, 0), capital,
                new ModelPoint(0, 0, 0), new ModelPoint(1, 0, 0), capital));
        assertTrue(DroneTraffic.conflicts(new ModelPoint(0, 2.4, 0), new ModelPoint(1, 2.4, 0), limp,
                new ModelPoint(0, 0, 0), new ModelPoint(1, 0, 0), capital));
    }

    @Test
    void changedOutboundRouteIsRecheckedBeforeTheBayReleasesItsDrone() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.POWERING_UP, 50);
        ModelPoint obstructed = report(rig, id).navigation().route().stream()
                .filter(point -> point.x() > 6).findFirst().orElseThrow();
        rig.airspace.block(new BlockCell((int) Math.floor(obstructed.x()), (int) Math.floor(obstructed.y()),
                (int) Math.floor(obstructed.z())));
        rig.runUntil(() -> view(rig, id).state() == DroneState.PREFLIGHT, 150);
        assertFalse(report(rig, id).navigation().route().contains(obstructed));
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 1000);
        redock(rig, id);
        assertEquals(1, rig.drones.launches());
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    void missingGeometryDuringRepairRefundsEscrowAndRetainsTheSameTask() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        var task = rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.REPAIRING, 500);
        assertFalse(rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().get(0).escrow().isEmpty());
        fog(rig, view(rig, id).pose(), 4);
        rig.run(50);
        assertEquals(Optional.of(task.id()), view(rig, id).task());
        assertEquals(DroneState.SCANNING, view(rig, id).state());
        assertEquals(DroneNavigationStatus.WAITING_AIRSPACE, report(rig, id).navigation().status());
        assertTrue(rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().get(0).escrow().isEmpty());
        assertEquals(1, rig.drones.holdCount(id, PLATING));
        assertEquals(0, rig.drones.repairsCompleted());
        rig.airspace.unknown.clear();
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 700);
        redock(rig, id);
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(1, rig.drones.launches());
    }

    @Test
    void unavailableDepartureTimesOutInTheCradleAndReturnsAllLoadedCargo() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        rig.destroy(PLATING, new BlockCell(18, 0, 6));
        rig.runUntil(() -> view(rig, id).state() == DroneState.POWERING_UP, 50);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        fog(rig, new ModelPoint(18.5, .5, 6.5), 5);
        rig.runUntil(() -> view(rig, id).fault().equals(Optional.of(DroneFaultCode.NAVIGATION_TIMEOUT)), 700);
        assertTrue(view(rig, id).state().docked());
        assertTrue(view(rig, id).task().isEmpty());
        assertEquals(2, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.holdCount(id, PLATING));
        assertEquals(0, rig.drones.repairsCompleted());
    }

    @Test
    void installingSavedFleetCancelsItsPreviousPlanningLifetime() {
        DroneRig rig = new DroneRig();
        DroneId id = fit(rig);
        BlockCell target = new BlockCell(18, 0, 6);
        rig.destroy(PLATING, target);
        fog(rig, target.centreInModel(), 5);
        rig.step();
        var request = new DroneNavigator.Request(SHIP.ship(), DroneRig.bay(1, ComponentGrade.STANDARD, 0).mouth(),
                target, ComponentGrade.STANDARD, false).ownedBy(id.value());
        assertTrue(rig.navigator.diagnostics(request).isPresent());
        rig.drones.install(rig.drones.snapshot(SHIP.ship()).orElseThrow());
        assertTrue(rig.navigator.diagnostics(request).isEmpty());
        rig.airspace.unknown.clear();
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1, 1000);
        redock(rig, id);
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }
}
