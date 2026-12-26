package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Physical bay clearance and flight reservations must agree when all six capital bays work together. */
class DroneBayTrafficTest {
    @Test
    void sharedBastionClearanceKeepsTheCompletePhysicalShaftAndRoofPockets() {
        DroneBaySite bay = bastionBays().get(0);
        assertEquals(List.of(
                BlockRegion.between(new BlockCell(5, 30, -89), new BlockCell(8, 51, -86)),
                BlockRegion.between(new BlockCell(3, 40, -89), new BlockCell(10, 40, -86))),
                DroneBayTravel.clearanceRegions(bay));
        assertTrue(DroneBayTravel.clearanceRegions(DroneRig.bay(1, ComponentGrade.CAPITAL, 0)).isEmpty(),
                "an aperture-only legacy bay has no installed vertical mechanism reservation");
    }

    @Test
    void anEscapeCannotEnterAnAdjacentActiveBaysReservation() {
        ModelPoint from = new ModelPoint(0, 2, 0);
        List<BlockRegion> regions = List.of(
                BlockRegion.between(new BlockCell(-1, 0, -1), new BlockCell(1, 10, 1)),
                BlockRegion.between(new BlockCell(-7, 0, -1), new BlockCell(-3, 10, 1)));
        List<ModelPoint> exits = DroneTraffic.exits(from,
                DroneAirframeBounds.of(ComponentGrade.CAPITAL, false), regions);
        assertFalse(exits.isEmpty());
        assertFalse(exits.stream().anyMatch(exit -> exit.x() < 0),
                "leaving the current bay to the left would sweep into the neighbouring active bay");
        assertTrue(exits.stream().anyMatch(exit -> exit.x() > 3.63),
                "the opposite side leaves room for the complete capital body and its traffic margin");
    }

    @Test
    void sixCapitalBaysRepairAndRecoverWithoutBlockingEachOthersMechanisms() {
        exerciseFleet(0, false);
    }

    @Test
    void healthyLongPressureCyclesDoNotStrandTheSixDroneFleet() {
        exerciseFleet(1265, false);
    }

    @Test
    void healthyLongPressureCyclesCompleteRepeatedSortiesFromPhysicalCargo() {
        exerciseFleet(1265, true);
    }

    @Test
    void anOutboundDroneFliesRoundABayInUseInsteadOfWaitingForItsPump() {
        MechanicalBays doors = new MechanicalBays();
        doors.pressureTicks = 1265;
        DroneRig rig = returningFleet(doors, DroneState.HOLDING, false, true, 74);
        DroneId outbound = DroneId.of(SHIP.ship(), 1);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        // On the far side of the second bay, which has just taken its own drone in, with a plate for the near side.
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), saved.drones().stream().map(drone -> drone.id().equals(outbound)
                        ? new DroneSnapshot(drone.id(), drone.bay(), drone.grade(), drone.designation(), drone.state(),
                                drone.health(), drone.battery(), new ModelPoint(.5, 41.5, -82.5),
                                List.of(new RepairMaterial(PLATING, 1)), List.of(), false) : drone).toList(),
                saved.nextActionSequence()));
        var task = rig.destroy(PLATING, new BlockCell(14, 39, -83));
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(outbound, task.id())).isEmpty());
        for (int tick = 0; tick < 400 && rig.drones.repairsCompleted() == 0; tick++) {
            rig.step();
            assertSeparated(doors.units.get());
        }
        assertEquals(DroneState.DOCKING, rig.drones.drone(DroneId.of(SHIP.ship(), 2)).orElseThrow().state(),
                "the bay is still busy with its own drone");
        assertEquals(1, rig.drones.repairsCompleted(),
                "thirty blocks round the shaft take 150 ticks, the pump 1,265: "
                        + rig.drones.consoleReport(SHIP.ship()).orElseThrow().units());
    }

    @Test
    void anAirborneReturnerRecoversBeforeItsNeighbourStartsAnotherLongLaunch() {
        MechanicalBays doors = new MechanicalBays();
        doors.pressureTicks = 1403;
        DroneRig rig = returningFleet(doors, DroneState.RETURN_APPROACH, false, true, 74);
        rig.stockLocker(PLATING, 4);
        rig.destroy(PLATING, new BlockCell(14, 39, -83));
        DroneId returning = DroneId.of(SHIP.ship(), 1);
        DroneId neighbour = DroneId.of(SHIP.ship(), 2);
        boolean launchedIntoReturn = false;
        for (int tick = 0; tick < 8000; tick++) {
            rig.step();
            List<DroneView> units = doors.units.get();
            assertSeparated(units);
            if (rig.drones.drone(neighbour).orElseThrow().state() == DroneState.PREFLIGHT) {
                ModelPoint pose = rig.drones.drone(returning).orElseThrow().pose();
                launchedIntoReturn |= DroneBayTravel.clearanceRegions(bastionBays().get(1)).stream()
                        .anyMatch(region -> DroneTraffic.intersects(pose, bastionBays().get(0).mouthPosition(),
                                DroneAirframeBounds.of(ComponentGrade.CAPITAL, false), region));
            }
            assertFalse(units.stream().anyMatch(unit -> unit.state() == DroneState.DISABLED_ADRIFT),
                    "a fresh launch must not spend an airborne returner's recovery battery");
            if (rig.drones.repairsCompleted() == 1 && units.stream().allMatch(unit -> settled(unit.state()))) {
                assertFalse(launchedIntoReturn, "the waiting return must clear its approach before a new launch");
                assertEquals(1, rig.drones.launches(), "new work must eventually launch after recovery clears");
                assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
                assertEquals(0, rig.drones.holdCount(returning, PLATING));
                assertEquals(0, rig.drones.holdCount(neighbour, PLATING));
                assertEquals(Set.of(1L, 2L), doors.recoveredBays);
                return;
            }
        }
        throw new AssertionError("both real mechanical recoveries and the deferred repair must finish: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    @Test
    void aReturnerEscapesThenFliesAroundTwoActiveRecoveryShaftsBeforeItsBatteryRunsOut() {
        exerciseReservedBypass(DroneState.RETURN_APPROACH, false, 34);
    }

    @Test
    void pausedEmergencyAndDamagedReturnsCanEscapeAndBypassAnActiveMechanism() {
        exerciseReservedBypass(DroneState.EMERGENCY_RECALL, true, 34);
        exerciseReservedBypass(DroneState.DAMAGED, true, 100);
    }

    @Test
    void aMovingPeerRequiresANewBayEscapeWithoutReleasingTheConstrainedOwner() {
        MechanicalBays doors = new MechanicalBays();
        DroneRig rig = new DroneRig(doors);
        List<DroneBaySite> bays = bastionBays().subList(0, 3);
        rig.fit(bays, 64);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "RETURN-" + bay.id(), true);
        }
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<ModelPoint> poses = List.of(DroneBayTravel.at(bays.get(0), 114).drone(),
                new ModelPoint(7.5, 41.5, -95.5), new ModelPoint(6.5, 41.5, -87.5));
        List<DroneSnapshot> units = saved.drones().stream().map(drone -> new DroneSnapshot(drone.id(), drone.bay(),
                drone.grade(), drone.designation(), drone.id().slot() == 1 ? DroneState.DOCKING
                        : DroneState.RETURN_APPROACH, drone.health(), drone.battery() / 2,
                poses.get(drone.id().slot() - 1), drone.id().slot() == 1 ? List.of()
                        : List.of(new RepairMaterial(PLATING, 1)), List.of(), drone.id().slot() == 2)).toList();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), units, saved.nextActionSequence()));
        doors.units = () -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
        doors.strokes.put(1L, 114);
        doors.strokes.put(2L, DroneBayTravel.end(bays.get(1)));
        doors.strokes.put(3L, DroneBayTravel.end(bays.get(2)));
        DroneId owner = DroneId.of(SHIP.ship(), 1), approaching = DroneId.of(SHIP.ship(), 2);
        DroneId escaping = DroneId.of(SHIP.ship(), 3);
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        ModelPoint originalEscape = null;
        boolean escapeBecameBlocked = false;
        for (int tick = 0; tick < 3_200; tick++) {
            rig.step();
            List<DroneView> current = doors.units.get();
            assertSeparated(current);
            assertFalse(current.stream().anyMatch(unit -> unit.state() == DroneState.DISABLED_ADRIFT),
                    "a new peer obstruction must replace the stale bay escape while its mechanism still owns priority");
            DroneView moving = rig.drones.drone(escaping).orElseThrow();
            if (originalEscape == null && moving.pose().z() < -87.6) {
                List<ModelPoint> route = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().stream()
                        .filter(unit -> unit.drone().id().equals(escaping)).findFirst().orElseThrow()
                        .navigation().route();
                originalEscape = route.get(route.size() - 1);
                assertTrue(originalEscape.z() < moving.pose().z(), "the actual initial escape points forward");
                ModelPoint peer = rig.drones.drone(approaching).orElseThrow().pose();
                assertFalse(DroneTraffic.conflicts(moving.pose(), originalEscape, body, peer, peer, body));
                assertTrue(DroneTraffic.clearExit(moving.pose(), originalEscape, body,
                        DroneBayTravel.clearanceRegions(bays.get(0))));
                assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Resume(approaching)).isEmpty());
            }
            if (originalEscape != null) {
                ModelPoint peer = rig.drones.drone(approaching).orElseThrow().pose();
                escapeBecameBlocked |= DroneTraffic.conflicts(moving.pose(), originalEscape, body, peer, peer, body);
            }
            if (DroneBayTravel.clearanceRegions(bays.get(0)).stream()
                    .anyMatch(region -> DroneTraffic.intersects(moving.pose(), moving.pose(), body, region))) {
                assertEquals(DroneState.DOCKING, rig.drones.drone(owner).orElseThrow().state());
                assertEquals(114, doors.strokes.get(1L), "the occupied mechanism must retain its physical interlock");
            }
            if (current.stream().allMatch(unit -> settled(unit.state()))) {
                assertTrue(escapeBecameBlocked, "a peer must really invalidate the first complete bay escape");
                assertEquals(Set.of(1L, 2L, 3L), doors.recoveredBays);
                assertEquals(2, rig.drones.lockerCount(SHIP.ship(), PLATING));
                for (DroneView unit : current) {
                    assertEquals(bays.get(unit.id().slot() - 1).dockPosition(), unit.pose());
                    assertEquals(0, rig.drones.holdCount(unit.id(), PLATING));
                    assertTrue(unit.batteryPercent() > 0);
                }
                return;
            }
        }
        throw new AssertionError("the fresh checked escape must free the owner and complete all recoveries: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    private static void exerciseReservedBypass(DroneState returnState, boolean paused, int batteryPercent) {
        MechanicalBays doors = new MechanicalBays();
        doors.pressureTicks = 1403;
        DroneRig rig = new DroneRig(doors);
        List<DroneBaySite> bays = bastionBays().subList(0, 3);
        rig.fit(bays, 64);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "BAY-" + bay.id().value(), true);
        }
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<DroneSnapshot> units = saved.drones().stream().map(drone -> {
            boolean flying = drone.id().slot() == 3;
            DroneBaySite bay = bays.get(drone.id().slot() - 1);
            return new DroneSnapshot(drone.id(), drone.bay(), drone.grade(), drone.designation(),
                    flying ? returnState : DroneState.DOCKING,
                    flying && returnState == DroneState.DAMAGED ? 20 : drone.health(),
                    flying ? drone.battery() * batteryPercent / 100 : drone.battery(),
                    flying ? new ModelPoint(6.5, 43.5, -90.2) : DroneBayTravel.at(bay, 114).drone(),
                    flying ? List.of(new RepairMaterial(PLATING, 1)) : List.of(), List.of(), flying && paused);
        }).toList();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), units, saved.nextActionSequence()));
        doors.units = () -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
        doors.strokes.put(1L, 114);
        doors.strokes.put(2L, 114);
        doors.strokes.put(3L, DroneBayTravel.end(bays.get(2)));
        for (int x = -25; x <= 25; x++) {
            for (int z = -99; z <= -65; z++) {
                rig.airspace.block(new BlockCell(x, 39, z));
            }
        }
        // Her own four-cell hatch is open for recovery, including the lower bounds of the limp airframe.
        for (int x = 5; x <= 8; x++) {
            for (int z = -79; z <= -76; z++) {
                rig.airspace.open(new BlockCell(x, 39, z));
            }
        }
        DroneId returning = DroneId.of(SHIP.ship(), 3);
        boolean bypassedWhileBothOwnersWorked = false;
        for (int tick = 0; tick < 4000; tick++) {
            rig.step();
            List<DroneView> current = doors.units.get();
            assertSeparated(current);
            assertFalse(current.stream().anyMatch(unit -> unit.state() == DroneState.DISABLED_ADRIFT),
                    "a safe route around existing recovery shafts must not wait out two full pressure cycles");
            if (rig.drones.drone(returning).orElseThrow().state() == DroneState.DOCKING
                    && current.stream().filter(unit -> unit.id().slot() != 3)
                            .allMatch(unit -> unit.state() == DroneState.DOCKING)) {
                bypassedWhileBothOwnersWorked = true;
            }
            if (current.stream().allMatch(unit -> settled(unit.state()))) {
                assertTrue(bypassedWhileBothOwnersWorked,
                        "the returning body must reach its own shaft while both other reservations remain active");
                assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
                assertEquals(0, rig.drones.holdCount(returning, PLATING));
                assertEquals(Set.of(1L, 2L, 3L), doors.recoveredBays);
                assertEquals(bays.get(2).dockPosition(), rig.drones.drone(returning).orElseThrow().pose());
                return;
            }
        }
        throw new AssertionError("the verified detour and all physical recoveries must finish: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    @Test
    void aReturnThatStartsDuringPowerUpIsRecheckedBeforeTheLiftStarts() {
        MechanicalBays doors = new MechanicalBays();
        doors.pressureTicks = 1403;
        DroneRig rig = returningFleet(doors, DroneState.HOLDING, true, false, 70);
        DroneId returning = DroneId.of(SHIP.ship(), 1);
        DroneId launcher = DroneId.of(SHIP.ship(), 2);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.stockLocker(PLATING, 4);
        var task = rig.destroy(PLATING, new BlockCell(14, 39, -83));
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(launcher, task.id())).isEmpty());
        rig.runUntil(() -> rig.drones.drone(launcher).orElseThrow().state() == DroneState.POWERING_UP, 200);
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Recall(returning)).isEmpty());
        // The queued crew order keeps its real load while the new return crosses the proposed launch shaft.
        rig.run(40);
        assertEquals(DroneState.POWERING_UP, rig.drones.drone(launcher).orElseThrow().state());
        assertEquals(0, doors.strokes.get(2L));
        assertEquals(1, rig.drones.holdCount(launcher, PLATING));
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && doors.units.get().stream().allMatch(unit -> settled(unit.state())), 7000);
        assertEquals(1, rig.drones.launches());
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.holdCount(launcher, PLATING));
        assertTrue(doors.units.get().stream().allMatch(unit -> unit.batteryPercent() > 0));
    }

    @Test
    void pausedOrdinaryReturnsDoNotReserveAnotherBaysApproach() {
        MechanicalBays doors = new MechanicalBays();
        DroneRig rig = returningFleet(doors, DroneState.RETURN_APPROACH, true, false, 74);
        rig.stockLocker(PLATING, 4);
        rig.destroy(PLATING, new BlockCell(14, 39, -83));
        DroneId launcher = DroneId.of(SHIP.ship(), 2);
        rig.runUntil(() -> rig.drones.drone(launcher).orElseThrow().state() == DroneState.PREFLIGHT, 200);
        assertEquals(1, rig.drones.launches());
        assertEquals(DroneState.RETURN_APPROACH,
                rig.drones.drone(DroneId.of(SHIP.ship(), 1)).orElseThrow().state());
    }

    @Test
    void pausedEmergencyAndDamagedReturnsKeepTheirMovingApproachPriority() {
        for (DroneState state : List.of(DroneState.EMERGENCY_RECALL, DroneState.DAMAGED)) {
            MechanicalBays doors = new MechanicalBays();
            DroneRig rig = returningFleet(doors, state, true, false, 74);
            // This state-policy check leaves room for the damaged airframe's lower swept bounds.
            rig.airspace.blocked.clear();
            rig.airspace.revision++;
            rig.stockLocker(PLATING, 4);
            rig.destroy(PLATING, new BlockCell(14, 39, -83));
            rig.step();
            assertEquals(0, rig.drones.launches(), "homeward still moves this paused state: " + state);
            assertTrue(settled(rig.drones.drone(DroneId.of(SHIP.ship(), 2)).orElseThrow().state()));
        }
    }

    @Test
    void aFailedUnrelatedBayDoesNotStopAutomaticWorkFromAHealthyBay() {
        MechanicalBays doors = new MechanicalBays();
        List<DroneBaySite> bays = new ArrayList<>(bastionBays().subList(0, 2));
        DroneBaySite third = new DroneBaySite(new DroneBayId(3), ComponentGrade.CAPITAL,
                new BlockCell(-20, 30, -88), new BlockCell(-20, 41, -88), Optional.empty(), DroneBayDesign.BASTION);
        bays.add(third);
        DroneRig rig = returningFleet(doors, DroneState.RETURN_APPROACH, false, false, 74, bays);
        doors.failedBays.add(1L);
        rig.drones.command(SHIP.ship(), new DroneCommand.Pause(DroneId.of(SHIP.ship(), 2)));
        DroneId launcher = DroneId.of(SHIP.ship(), 3);
        rig.stockLocker(PLATING, 4);
        rig.destroy(PLATING, new BlockCell(-14, 39, -88));
        rig.runUntil(() -> rig.drones.drone(launcher).orElseThrow().state() == DroneState.TRANSIT, 500);
        assertEquals(1, rig.drones.launches());
    }

    @Test
    void aCrewLaunchOrderWaitsForTheReturnThenContinuesWithTheSameMaterial() {
        MechanicalBays doors = new MechanicalBays();
        DroneRig rig = returningFleet(doors, DroneState.RETURN_APPROACH, false, false, 74);
        DroneId launcher = DroneId.of(SHIP.ship(), 2);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.stockLocker(PLATING, 4);
        var task = rig.destroy(PLATING, new BlockCell(14, 39, -83));
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(launcher, task.id())).isEmpty());
        rig.step();
        assertEquals(0, rig.drones.launches());
        assertEquals(4, rig.drones.lockerCount(SHIP.ship(), PLATING));
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && doors.units.get().stream().allMatch(unit -> settled(unit.state())), 2000);
        assertEquals(1, rig.drones.launches());
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
        assertEquals(0, rig.drones.holdCount(launcher, PLATING));
    }

    @Test
    void anOldOutboundFaultCannotForfeitAFreshRecallApproach() {
        MechanicalBays doors = new MechanicalBays();
        DroneRig rig = returningFleet(doors, DroneState.HOLDING, true, false, 74);
        DroneId returning = DroneId.of(SHIP.ship(), 1);
        DroneId launcher = DroneId.of(SHIP.ship(), 2);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.step(); // Publish actual healthy bay power before isolating the stale outbound fault.
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Resume(returning)).isEmpty());
        rig.stockLocker(PLATING, 4);
        var task = rig.destroy(PLATING, new BlockCell(14, 39, -83));
        BlockCell temporaryBlock = new BlockCell(6, 41, -79);
        rig.airspace.block(temporaryBlock);
        assertEquals(Optional.of(DroneFaultCode.NAVIGATION_START_BLOCKED),
                rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(returning, task.id())));
        rig.airspace.open(temporaryBlock);
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.Recall(returning)).isEmpty());
        assertEquals(Optional.of(DroneFaultCode.NAVIGATION_START_BLOCKED),
                rig.drones.drone(returning).orElseThrow().fault());
        assertTrue(rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(launcher, task.id())).isEmpty());
        assertEquals(0, rig.drones.launches(), "the cleared outbound fault is not evidence against the new return");
        rig.runUntil(() -> rig.drones.repairsCompleted() == 1
                && doors.units.get().stream().allMatch(unit -> settled(unit.state())), 2000);
        assertEquals(3, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    private static DroneRig returningFleet(MechanicalBays doors, DroneState state, boolean paused,
            boolean neighbourRecovering, int batteryPercent) {
        return returningFleet(doors, state, paused, neighbourRecovering, batteryPercent, bastionBays().subList(0, 2));
    }

    private static DroneRig returningFleet(MechanicalBays doors, DroneState state, boolean paused,
            boolean neighbourRecovering, int batteryPercent, List<DroneBaySite> bays) {
        DroneRig rig = new DroneRig(doors);
        rig.fit(bays, 64);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "BAY-" + bay.id().value(), true);
        }
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<DroneSnapshot> units = saved.drones().stream().map(drone -> {
            boolean returning = drone.id().slot() == 1;
            DroneState next = returning ? state : neighbourRecovering ? DroneState.DOCKING : drone.state();
            ModelPoint pose = returning ? new ModelPoint(6.5, 41.5, -78.64)
                    : neighbourRecovering ? bays.get(1).mouthPosition() : drone.pose();
            long battery = drone.battery() * (returning ? batteryPercent : 90) / 100;
            return new DroneSnapshot(drone.id(), drone.bay(), drone.grade(), drone.designation(), next,
                    next == DroneState.DAMAGED ? 20 : drone.health(), battery, pose,
                    drone.hold(), drone.escrow(), returning && paused);
        }).toList();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), units, saved.nextActionSequence()));
        doors.units = () -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
        doors.strokes.put(1L, DroneBayTravel.end(bays.get(0)));
        doors.strokes.put(2L, neighbourRecovering ? DroneBayTravel.end(bays.get(1)) : 0);
        for (int x = -25; x <= 25; x++) {
            for (int z = -99; z <= -65; z++) {
                rig.airspace.block(new BlockCell(x, 39, z));
            }
        }
        return rig;
    }

    private static void exerciseFleet(int pressureTicks, boolean coldCargo) {
        MechanicalBays doors = new MechanicalBays();
        doors.pressureTicks = pressureTicks;
        DroneRig rig = new DroneRig(doors);
        doors.units = () -> rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
        List<DroneBaySite> bays = bastionBays();
        rig.fit(bays, 2048);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "BAY-" + bay.id().value(), true);
        }
        if (coldCargo) {
            rig.cargo.put(SHIP.ship(), PLATING, 512);
        } else {
            rig.stockLocker(PLATING, 512);
        }
        // The real dorsal targets surround the six shafts. A solid roof forbids a shortcut through the hull.
        for (int x = -25; x <= 25; x++) {
            for (int z = -99; z <= -65; z++) {
                for (int y = 35; y <= 39; y++) {
                    rig.airspace.block(new BlockCell(x, y, z));
                }
            }
        }
        for (int x : new int[]{14, -14}) {
            for (int z : new int[]{-89, -83, -77}) {
                for (int dx : new int[]{0, -1}) {
                    rig.destroy(PLATING, new BlockCell(x + dx, 39, z));
                }
            }
        }
        int maximumAway = 0;
        int cargoBefore = rig.cargo.count(SHIP.ship(), PLATING);
        for (int tick = 0; tick < (coldCargo ? 16000 : 8000); tick++) {
            rig.step();
            int cargoNow = rig.cargo.count(SHIP.ship(), PLATING);
            assertTrue(cargoBefore - cargoNow >= 0
                            && cargoBefore - cargoNow <= RepairDroneTuning.defaults().cargoItemsPerTick(),
                    "physical withdrawals must obey the real per-tick cargo budget");
            cargoBefore = cargoNow;
            List<DroneView> units = doors.units.get();
            maximumAway = Math.max(maximumAway, (int) units.stream().filter(unit -> unit.state().away()).count());
            assertFalse(units.stream().anyMatch(unit -> unit.state() == DroneState.DISABLED_ADRIFT),
                    () -> "bay traffic stranded a powered drone: " + rig.drones.consoleReport(SHIP.ship()));
            if (pressureTicks > 0) {
                assertFalse(units.stream().anyMatch(unit -> unit.fault()
                                .filter(fault -> fault == DroneFaultCode.NAVIGATION_TIMEOUT).isPresent()),
                        "healthy pressure progress must not age a dependent bay hold into a navigation timeout");
            }
            assertSeparated(units);
            if (rig.drones.repairsCompleted() == 12 && units.stream().allMatch(unit -> settled(unit.state()))) {
                assertEquals(500, rig.cargo.count(SHIP.ship(), PLATING)
                        + rig.drones.lockerCount(SHIP.ship(), PLATING));
                for (DroneView unit : units) {
                    assertEquals(0, rig.drones.holdCount(unit.id(), PLATING));
                    assertEquals(bays.get((int) unit.bay().value() - 1).dockPosition(), unit.pose());
                    assertEquals(0, doors.strokes.get(unit.bay().value()));
                }
                assertEquals(6, maximumAway, "the regression must exercise all six machines together");
                assertEquals(6, doors.recoveredBays.size(), "all machines must physically descend into their bays");
                if (coldCargo) {
                    assertTrue(rig.drones.itemsResupplied() >= 12, "only real withdrawals may supply repairs");
                    assertTrue(rig.drones.launches() > 6, "cold physical cargo requires repeated loaded sorties");
                }
                return;
            }
        }
        throw new AssertionError("six real bay clearances must allow all repairs and physical recovery: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    private static boolean settled(DroneState state) {
        return state == DroneState.DOCKED_IDLE || state == DroneState.DOCKED_CHARGING;
    }

    private static List<DroneBaySite> bastionBays() {
        List<DroneBaySite> bays = new ArrayList<>();
        for (int x : new int[]{6, -5}) {
            for (int z : new int[]{-88, -83, -78}) {
                bays.add(new DroneBaySite(new DroneBayId(bays.size() + 1), ComponentGrade.CAPITAL,
                        new BlockCell(x, 30, z), new BlockCell(x, 41, z), Optional.empty(), DroneBayDesign.BASTION));
            }
        }
        return bays;
    }

    private static void assertSeparated(List<DroneView> units) {
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        for (int i = 0; i < units.size(); i++) {
            for (int j = i + 1; j < units.size(); j++) {
                ModelPoint a = units.get(i).pose(), b = units.get(j).pose();
                boolean apart = a.y() + body.above() <= b.y() - body.below()
                        || b.y() + body.above() <= a.y() - body.below()
                        || Math.abs(a.x() - b.x()) >= 2 * body.radius()
                        || Math.abs(a.z() - b.z()) >= 2 * body.radius();
                assertTrue(apart, () -> "capital bodies overlap: " + a + " and " + b);
            }
        }
    }

    /** The production mechanical stroke with the physical adapter's exact shaft and roof-pocket entity guard. */
    private static final class MechanicalBays implements DroneBayDoorPort {
        final Map<Long, Integer> strokes = new HashMap<>();
        final Map<Long, Intent> pumpGates = new HashMap<>();
        final Map<Long, Integer> pumpRemaining = new HashMap<>();
        final Set<Long> recoveredBays = new HashSet<>();
        final Set<Long> failedBays = new HashSet<>();
        Supplier<List<DroneView>> units = List::of;
        int pressureTicks;

        @Override
        public boolean open(ShipKey ship, DroneBaySite bay) {
            return true;
        }

        @Override
        public void close(ShipKey ship, DroneBaySite bay) {
        }

        @Override
        public OptionalInt recoveryDelayTicks(ShipKey ship, DroneBaySite bay) {
            return OptionalInt.of(pressureTicks);
        }

        @Override
        public Step move(ShipKey ship, DroneBaySite bay, Intent intent, ModelPoint position, TickStamp now) {
            if (failedBays.contains(bay.id().value())) {
                return new Step(position, false, DroneFaultCode.BAY_DAMAGED);
            }
            int before = strokes.getOrDefault(bay.id().value(), 0);
            if (intent == Intent.LAUNCH || intent == Intent.RECOVER) {
                for (DroneView other : units.get()) {
                    if (!other.bay().equals(bay.id()) && other.state() != DroneState.DESTROYED
                            && obstructs(bay, other)) {
                        return new Step(position, false, DroneFaultCode.BAY_OBSTRUCTED);
                    }
                }
            }
            if (intent == Intent.LAUNCH && before == 135 || intent == Intent.RECOVER && before == 97) {
                if (pumpGates.get(bay.id().value()) != intent) {
                    pumpGates.put(bay.id().value(), intent);
                    pumpRemaining.put(bay.id().value(), pressureTicks);
                }
                int remaining = pumpRemaining.getOrDefault(bay.id().value(), 0);
                if (remaining > 0) {
                    pumpRemaining.put(bay.id().value(), remaining - 1);
                    // Controlled physical-progress evidence, not a simulated atmosphere or a free battery.
                    return new Step(position, false, DroneFaultCode.BAY_INTERLOCK, true);
                }
            }
            boolean outward = intent == Intent.LAUNCH || intent == Intent.EMPTY;
            int stroke = outward ? Math.min(DroneBayTravel.end(bay), before + 1) : Math.max(0, before - 1);
            strokes.put(bay.id().value(), stroke);
            if (intent == Intent.RECOVER && before > 0 && stroke == 0) {
                recoveredBays.add(bay.id().value());
            }
            ModelPoint next = intent == Intent.LAUNCH || intent == Intent.RECOVER
                    ? DroneBayTravel.at(bay, stroke).drone() : position;
            return new Step(next, outward ? stroke == DroneBayTravel.end(bay) : stroke == 0, null);
        }

        private static boolean obstructs(DroneBaySite bay, DroneView other) {
            ModelPoint p = other.pose();
            DroneAirframeBounds body = DroneAirframeBounds.of(other.grade(), other.state() == DroneState.DAMAGED);
            BlockCell dock = bay.dock();
            // Independent dimensions match PhysicalDroneBays: a four-cell shaft through roof+12 inclusive.
            boolean shaft = overlaps(p.x() - body.radius(), p.x() + body.radius(), dock.x() - 1, dock.x() + 3)
                    && overlaps(p.y() - body.below(), p.y() + body.above(), dock.y(), bay.mouth().y() + 11)
                    && overlaps(p.z() - body.radius(), p.z() + body.radius(), dock.z() - 1, dock.z() + 3);
            boolean pockets = overlaps(p.x() - body.radius(), p.x() + body.radius(), dock.x() - 3, dock.x() + 5)
                    && overlaps(p.y() - body.below(), p.y() + body.above(), bay.mouth().y() - 1, bay.mouth().y())
                    && overlaps(p.z() - body.radius(), p.z() + body.radius(), dock.z() - 1, dock.z() + 3);
            return shaft || pockets;
        }

        private static boolean overlaps(double min, double max, double otherMin, double otherMax) {
            return min < otherMax && max > otherMin;
        }
    }
}
