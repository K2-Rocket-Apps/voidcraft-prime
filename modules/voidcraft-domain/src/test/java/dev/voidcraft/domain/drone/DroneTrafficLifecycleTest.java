package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Integration coverage for contention between independent missions, beyond reservation geometry alone. */
class DroneTrafficLifecycleTest {
    @Test
    void aMovingPeerInvalidatesAnOrdinaryHoldBeforeTwoReturnersExhaustTheirBatteries() {
        DroneRig rig = new DroneRig();
        List<DroneBaySite> bays = List.of(returnBay(1, 4, 20), returnBay(2, 20, 1), returnBay(3, 30, 0));
        rig.fit(bays, 64);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "RETURN-" + bay.id(), true);
        }
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<ModelPoint> poses = List.of(new ModelPoint(4.5, 10.5, .5), new ModelPoint(-6.5, 10.5, 1.5),
                new ModelPoint(.5, 10.5, .5));
        List<DroneSnapshot> units = saved.drones().stream().map(drone -> new DroneSnapshot(drone.id(), drone.bay(),
                drone.grade(), drone.designation(), DroneState.RETURN_APPROACH, drone.health(), drone.battery() / 2,
                poses.get(drone.id().slot() - 1), List.of(new RepairMaterial(PLATING, 1)), List.of(),
                drone.id().slot() != 3)).toList();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), units, saved.nextActionSequence()));
        // A low passage makes the initial checked hold horizontal; it does not obstruct the eventual home routes.
        for (int x = -4; x <= 4; x++) {
            for (int z = -2; z <= 2; z++) {
                rig.airspace.block(new BlockCell(x, 8, z));
                rig.airspace.block(new BlockCell(x, 13, z));
            }
        }
        DroneId first = DroneId.of(SHIP.ship(), 1), approaching = DroneId.of(SHIP.ship(), 2);
        DroneId yielding = DroneId.of(SHIP.ship(), 3);
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        ModelPoint initialHold = null;
        boolean holdBecameBlocked = false;
        for (int tick = 0; tick < 3_200; tick++) {
            rig.step();
            List<DroneView> current = rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
            for (int a = 0; a < current.size(); a++) {
                for (int b = a + 1; b < current.size(); b++) {
                    assertSeparated(current.get(a), current.get(b));
                }
            }
            assertFalse(current.stream().anyMatch(unit -> unit.state() == DroneState.DISABLED_ADRIFT),
                    "a once-clear hold must be reconsidered when a moving peer makes its remaining sweep stale");
            DroneView moving = rig.drones.drone(yielding).orElseThrow();
            if (initialHold == null && moving.pose().x() < .4) {
                List<ModelPoint> route = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().stream()
                        .filter(unit -> unit.drone().id().equals(yielding)).findFirst().orElseThrow()
                        .navigation().route();
                initialHold = route.get(route.size() - 1);
                assertTrue(initialHold.x() < moving.pose().x(), "the controller must really choose the leftward hold");
                for (DroneView peer : current) {
                    if (!peer.id().equals(yielding)) {
                        assertFalse(DroneTraffic.conflicts(moving.pose(), initialHold, body, peer.pose(), peer.pose(),
                                body), "the original complete hold sweep was clear before its peers resumed");
                    }
                }
                assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Resume(first)).isEmpty());
                assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Resume(approaching)).isEmpty());
            }
            if (initialHold != null) {
                ModelPoint peer = rig.drones.drone(approaching).orElseThrow().pose();
                holdBecameBlocked |= DroneTraffic.conflicts(moving.pose(), initialHold, body, peer, peer, body);
            }
            if (current.stream().allMatch(unit -> unit.state() == DroneState.DOCKED_IDLE
                    || unit.state() == DroneState.DOCKED_CHARGING)) {
                assertTrue(holdBecameBlocked, "a peer must enter the formerly clear hold sweep during real flight");
                assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
                assertEquals(0, rig.drones.repairsCompleted());
                for (DroneView unit : current) {
                    assertEquals(bays.get(unit.id().slot() - 1).dockPosition(), unit.pose());
                    assertEquals(0, rig.drones.holdCount(unit.id(), PLATING));
                    assertTrue(unit.batteryPercent() > 0);
                }
                return;
            }
        }
        throw new AssertionError("all three returns must physically dock and return their held materials: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    @Test
    void twoReturnersThatStopExactlyTheGapApartBothFlyOn() {
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        // Two bodies and the gap are 3.36 blocks; summed from either side the doubles differ in the last place.
        ModelPoint one = new ModelPoint(4.52, 10.5, -1.5), other = new ModelPoint(1.16, 10.5, 1.5);
        assertFalse(DroneTraffic.conflicts(one, one, body, other, other, body), "the gap itself is clear for one");
        assertFalse(DroneTraffic.conflicts(other, other, body, one, one, body), "and for the other");
        assertTrue(DroneTraffic.conflicts(one, one, body, new ModelPoint(1.17, 10.5, 1.5), other, body),
                "a hundredth of a block closer is not");
        DroneRig rig = new DroneRig();
        List<DroneBaySite> bays = List.of(returnBay(1, 14, 15), returnBay(2, -14, -15));
        rig.fit(bays, 64);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "RETURN-" + bay.id(), true);
        }
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), saved.drones().stream().map(drone -> new DroneSnapshot(drone.id(),
                        drone.bay(), drone.grade(), drone.designation(), DroneState.RETURN_APPROACH, drone.health(),
                        drone.battery() / 2, drone.id().slot() == 1 ? one : other, List.of(), List.of(), false))
                        .toList(), saved.nextActionSequence()));
        // Both fly apart from the first tick: thirty blocks at a fifth of a block a tick, ramps and the cradle.
        rig.runUntil(() -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .allMatch(unit -> unit.state().docked()), 400);
    }

    private static DroneBaySite returnBay(long id, int x, int z) {
        return new DroneBaySite(new DroneBayId(id), ComponentGrade.CAPITAL, new BlockCell(x, 10, z),
                new BlockCell(x - 2, 10, z), Optional.empty());
    }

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
