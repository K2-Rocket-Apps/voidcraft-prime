package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayDesign;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A production ordinary return, without peers or reservations, at an even-width bay mouth. */
class DroneOrdinaryReturnEndpointTest {
    @TempDir
    Path temporary;

    private static final BlockCell OBSTRUCTION = new BlockCell(0, 0, 2);
    private static final BlockCollisionBox SHAPE = new BlockCollisionBox(.4375, 0, .5625, .5, 1, .625);
    private static final ModelPoint START = new ModelPoint(.1, .5, .9);
    private static final DroneAirframeBounds BODY = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);

    @Test
    void anOrdinaryReturnUsesTheClearDetourToThePhysicalMouthAndCompletesRecovery() throws Exception {
        DroneBaySite bay = new DroneBaySite(new DroneBayId(1), ComponentGrade.CAPITAL,
                new BlockCell(0, -11, 0), new BlockCell(0, 0, 0), Optional.empty(), DroneBayDesign.BASTION);
        MechanicalBay doors = new MechanicalBay(bay);
        DroneRig rig = new DroneRig(doors);
        rig.fit(List.of(bay), 16);
        rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "RETURN-ONLY", true);
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        DroneSnapshot original = saved.drones().get(0);
        DroneSnapshot returning = new DroneSnapshot(original.id(), original.bay(), original.grade(),
                original.designation(), DroneState.RETURN_APPROACH, original.health(), original.battery(), START,
                List.of(new RepairMaterial(PLATING, 1)), List.of(), false);
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), List.of(returning), saved.nextActionSequence()));
        rig.airspace.blockShape(OBSTRUCTION, List.of(SHAPE));

        // The same committed thin-shape seed used by the physical-arrival navigator regression.
        // The complete return is feasible, but replacing its physical endpoint by the cell centre is unsound.
        ModelPoint mouth = bay.mouthPosition();
        ModelPoint detour = new BlockCell(1, 0, 0).centreInModel();
        assertEquals(new ModelPoint(1, .5, 1), mouth);
        assertFalse(DroneCollision.sweep(START, bay.mouth().centreInModel(), BODY, OBSTRUCTION, List.of(SHAPE)));
        assertFalse(DroneCollision.sweep(mouth, mouth, BODY, OBSTRUCTION, List.of(SHAPE)));
        assertTrue(DroneCollision.sweep(START, mouth, BODY, OBSTRUCTION, List.of(SHAPE)));
        assertFalse(DroneCollision.sweep(START, detour, BODY, OBSTRUCTION, List.of(SHAPE)));
        assertFalse(DroneCollision.sweep(detour, mouth, BODY, OBSTRUCTION, List.of(SHAPE)));
        assertFalse(DroneCollision.sweep(mouth, bay.dockPosition(), BODY, OBSTRUCTION, List.of(SHAPE)));
        assertEquals(208, DroneBayTravel.end(bay));
        assertEquals(100, RepairDroneTuning.defaults().maxReturnAttempts());

        Path trace = Path.of(System.getProperty("endpoint.trace", temporary.resolve("return.csv").toString()));
        Files.createDirectories(trace.getParent());
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(trace))) {
            out.println("tick,state,x,y,z,battery,batteryPercent,health,fault,navigation,wait,replans,returnTicks,"
                    + "route,bayStroke,recoveryMoves,held,locker");
            write(out, rig, doors);
            for (int tick = 0; tick < 6_500; tick++) {
                ModelPoint before = rig.drones.drone(original.id()).orElseThrow().pose();
                rig.step();
                DroneView unit = rig.drones.drone(original.id()).orElseThrow();
                write(out, rig, doors);
                assertEquals(1, rig.drones.fleet(SHIP.ship()).orElseThrow().drones().size(),
                        "no peer or constrained-bay hold may redirect this ordinary return");
                assertFalse(DroneCollision.sweep(before, unit.pose(), BODY, OBSTRUCTION, List.of(SHAPE)),
                        "every actual body movement must remain clear of the real partial block shape");
                assertEquals(250, unit.health());
                assertEquals(1, rig.drones.holdCount(unit.id(), PLATING)
                        + rig.drones.lockerCount(SHIP.ship(), PLATING), "the carried item must remain conserved");
                assertFalse(unit.state() == DroneState.DISABLED_ADRIFT || unit.state() == DroneState.DESTROYED,
                        () -> "a full-charge return with a two-segment clear detour must not be lost: tick="
                                + rig.now().tick() + " " + rig.drones.consoleReport(SHIP.ship()));
                if (unit.state() == DroneState.DOCKED_IDLE || unit.state() == DroneState.DOCKED_CHARGING) {
                    assertEquals(bay.dockPosition(), unit.pose());
                    assertTrue(doors.recovered);
                    assertEquals(208, doors.recoveryMoves);
                    assertEquals(0, doors.stroke);
                    assertTrue(unit.batteryPercent() > 0);
                    assertEquals(0, rig.drones.holdCount(unit.id(), PLATING));
                    assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
                    return;
                }
            }
        }
        throw new AssertionError("the clear ordinary return did not finish physical recovery: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    @Test
    void anAirborneRetaskChecksItsReturnAgainstTheClearPhysicalMouth() throws Exception {
        DroneBaySite bay = new DroneBaySite(new DroneBayId(1), ComponentGrade.CAPITAL,
                new BlockCell(0, -11, 0), new BlockCell(0, 0, 0), Optional.empty(), DroneBayDesign.BASTION);
        BlockCell outsideShaft = new BlockCell(-2, 0, 0);
        BlockCell target = new BlockCell(12, 0, 0);
        BlockCell staging = new BlockCell(12, 0, 3);
        MechanicalBay doors = new MechanicalBay(bay);
        DroneRig rig = new DroneRig(doors);
        rig.fit(List.of(bay), 16);
        rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "REASSIGN-ONLY", true);
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        DroneSnapshot original = saved.drones().get(0);
        DroneSnapshot holding = new DroneSnapshot(original.id(), original.bay(), original.grade(),
                original.designation(), DroneState.HOLDING, original.health(), original.battery(),
                staging.centreInModel(), List.of(new RepairMaterial(PLATING, 1)), List.of(), false);
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), List.of(holding), saved.nextActionSequence()));
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        rig.airspace.block(outsideShaft);
        var task = rig.destroy(PLATING, target);
        rig.step(); // Observe actual standby power before issuing the public airborne order.
        assertTrue(rig.drones.consoleReport(SHIP.ship()).orElseThrow().bays().get(0).powered());
        assertEquals(DroneState.HOLDING, rig.drones.drone(original.id()).orElseThrow().state());

        // This obstruction is outside the physical adapter's entire shaft and roof-pocket volumes.
        for (var region : DroneBayTravel.clearanceRegions(bay)) {
            boolean overlap = outsideShaft.x() < region.max().x() + 1 && outsideShaft.x() + 1 > region.min().x()
                    && outsideShaft.y() < region.max().y() + 1 && outsideShaft.y() + 1 > region.min().y()
                    && outsideShaft.z() < region.max().z() + 1 && outsideShaft.z() + 1 > region.min().z();
            assertFalse(overlap, "the real bay obstruction guard must remain clear");
        }
        assertFalse(DroneCollision.sweep(bay.mouthPosition(), bay.dockPosition(), BODY,
                outsideShaft, List.of(BlockCollisionBox.FULL_CELL)));
        assertTrue(DroneCollision.sweep(bay.mouth().centreInModel(), bay.mouth().centreInModel(), BODY,
                outsideShaft, List.of(BlockCollisionBox.FULL_CELL)));

        // The prospective return uses the same post-repair obstacle as production dispatch.
        DroneNavigator independent = new DroneNavigator(rig.airspace);
        var centred = new DroneNavigator.Request(SHIP.ship(), staging, bay.mouth(), ComponentGrade.CAPITAL, true)
                .withBlockedCell(target);
        var rejected = assertInstanceOf(DroneNavigator.Plan.Unreachable.class,
                finish(independent, centred, 1));
        assertEquals(DroneNavigator.FailureReason.NO_WORK_POSITION, rejected.reason());
        var physical = centred.arrivingAt(bay.mouthPosition());
        var safe = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(independent, physical, 501));
        ModelPoint previous = staging.centreInModel();
        for (BlockCell cell : safe.path()) {
            ModelPoint next = physical.position(cell);
            assertFalse(DroneCollision.sweep(previous, next, BODY, outsideShaft,
                    List.of(BlockCollisionBox.FULL_CELL)));
            assertFalse(DroneCollision.sweep(previous, next, BODY, target, List.of(BlockCollisionBox.FULL_CELL)));
            previous = next;
        }
        assertEquals(bay.mouthPosition(), previous);

        Path trace = Path.of(System.getProperty("retask.trace", temporary.resolve("retask.csv").toString()));
        Files.createDirectories(trace.getParent());
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(trace))) {
            out.println("tick,state,x,y,z,battery,batteryPercent,health,fault,navigation,assigned,repairs,pending,"
                    + "held,locker,bayStroke,recoveryMoves,route");
            var refusal = rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(original.id(), task.id()));
            writeRetask(out, rig, doors);
            assertTrue(refusal.isEmpty(), () -> "the complete physical bay is clear and the post-repair return "
                    + "has a checked route, but airborne reassignment refused: " + refusal + " "
                    + rig.drones.consoleReport(SHIP.ship()));
            for (int tick = 0; tick < 1_600; tick++) {
                ModelPoint before = rig.drones.drone(original.id()).orElseThrow().pose();
                rig.step();
                DroneView unit = rig.drones.drone(original.id()).orElseThrow();
                writeRetask(out, rig, doors);
                assertFalse(DroneCollision.sweep(before, unit.pose(), BODY, outsideShaft,
                        List.of(BlockCollisionBox.FULL_CELL)));
                assertFalse(DroneCollision.sweep(before, unit.pose(), BODY, target,
                        List.of(BlockCollisionBox.FULL_CELL)), "the restored target is solid for the entire mission");
                assertEquals(250, unit.health());
                assertFalse(unit.state() == DroneState.DISABLED_ADRIFT || unit.state() == DroneState.DESTROYED);
                assertEquals(1, unit.held() + rig.drones.lockerCount(SHIP.ship(), PLATING)
                        + rig.drones.repairsCompleted(), "exact paid material conservation including escrow");
                if (unit.state() == DroneState.DOCKED_IDLE || unit.state() == DroneState.DOCKED_CHARGING) {
                    assertEquals(1, rig.drones.repairsCompleted());
                    assertEquals(PLATING, rig.blocks.cells.get(target));
                    assertTrue(rig.repairs.tasks(SHIP).isEmpty());
                    assertEquals(bay.dockPosition(), unit.pose());
                    assertTrue(doors.recovered);
                    assertEquals(208, doors.recoveryMoves);
                    assertEquals(0, doors.stroke);
                    assertTrue(unit.batteryPercent() > 0);
                    assertEquals(0, unit.held());
                    assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
                    return;
                }
            }
        }
        throw new AssertionError("the paid retask and physical recovery did not complete: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    @Test
    void anAutomaticDockedLaunchUsesACheckedDepartureAtThePhysicalMouth() throws Exception {
        DroneBaySite bay = new DroneBaySite(new DroneBayId(1), ComponentGrade.CAPITAL,
                new BlockCell(0, -11, 0), new BlockCell(0, 0, 0), Optional.empty(), DroneBayDesign.BASTION);
        BlockCell outsideShaft = new BlockCell(-2, 0, 0);
        BlockCell target = new BlockCell(12, 0, 0);
        MechanicalBay doors = new MechanicalBay(bay);
        doors.stroke = 0;
        DroneRig rig = new DroneRig(doors);
        rig.fit(List.of(bay), 16);
        var id = rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "AUTO-ONLY", true);
        rig.stockLocker(PLATING, 1);
        rig.airspace.block(outsideShaft);
        var task = rig.destroy(PLATING, target);
        assertTrue(rig.drones.snapshot(SHIP.ship()).orElseThrow().behavior().auto());
        for (var region : DroneBayTravel.clearanceRegions(bay)) {
            boolean overlap = outsideShaft.x() < region.max().x() + 1 && outsideShaft.x() + 1 > region.min().x()
                    && outsideShaft.y() < region.max().y() + 1 && outsideShaft.y() + 1 > region.min().y()
                    && outsideShaft.z() < region.max().z() + 1 && outsideShaft.z() + 1 > region.min().z();
            assertFalse(overlap);
        }
        assertFalse(DroneCollision.sweep(bay.dockPosition(), bay.mouthPosition(), BODY,
                outsideShaft, List.of(BlockCollisionBox.FULL_CELL)));
        DroneNavigator independent = new DroneNavigator(rig.airspace);
        var centred = new DroneNavigator.Request(SHIP.ship(), bay.mouth(), target, ComponentGrade.CAPITAL, false);
        var rejected = assertInstanceOf(DroneNavigator.Plan.Unreachable.class, finish(independent, centred, 1));
        assertEquals(DroneNavigator.FailureReason.START_BLOCKED, rejected.reason());
        BlockCell departure = independent.departureAvoiding(centred, bay.mouthPosition(), new TickStamp(501))
                .orElseThrow();
        var checked = centred.startingAt(departure);
        var safe = assertInstanceOf(DroneNavigator.Plan.Found.class, finish(independent, checked, 502));
        ModelPoint previous = bay.mouthPosition();
        for (BlockCell cell : safe.path()) {
            ModelPoint next = checked.position(cell);
            assertFalse(DroneCollision.sweep(previous, next, BODY, outsideShaft,
                    List.of(BlockCollisionBox.FULL_CELL)));
            assertFalse(DroneCollision.sweep(previous, next, BODY, target, List.of(BlockCollisionBox.FULL_CELL)));
            // Each exact connector is also the safe reverse return; no cell-centre substitution is allowed.
            assertFalse(DroneCollision.sweep(next, previous, BODY, outsideShaft,
                    List.of(BlockCollisionBox.FULL_CELL)));
            assertFalse(DroneCollision.sweep(next, previous, BODY, target, List.of(BlockCollisionBox.FULL_CELL)));
            previous = next;
        }

        Path trace = Path.of(System.getProperty("docked.trace", temporary.resolve("docked.csv").toString()));
        Files.createDirectories(trace.getParent());
        boolean assigned = false;
        boolean flew = false;
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(trace))) {
            out.println("tick,state,x,y,z,battery,batteryPercent,health,fault,navigation,assigned,repairs,pending,"
                    + "held,locker,bayStroke,recoveryMoves,route");
            writeRetask(out, rig, doors);
            for (int tick = 0; tick < 1_600; tick++) {
                ModelPoint before = rig.drones.drone(id).orElseThrow().pose();
                rig.step();
                DroneView unit = rig.drones.drone(id).orElseThrow();
                writeRetask(out, rig, doors);
                assigned |= unit.task().equals(Optional.of(task.id()));
                flew |= unit.state() == DroneState.TRANSIT;
                assertTrue(rig.drones.consoleReport(SHIP.ship()).orElseThrow().bays().get(0).powered());
                assertFalse(DroneCollision.sweep(before, unit.pose(), BODY, outsideShaft,
                        List.of(BlockCollisionBox.FULL_CELL)));
                assertFalse(DroneCollision.sweep(before, unit.pose(), BODY, target,
                        List.of(BlockCollisionBox.FULL_CELL)));
                assertEquals(250, unit.health());
                assertFalse(unit.state() == DroneState.DISABLED_ADRIFT || unit.state() == DroneState.DESTROYED);
                assertEquals(1, unit.held() + rig.drones.lockerCount(SHIP.ship(), PLATING)
                        + rig.drones.repairsCompleted());
                if (rig.now().tick() >= 100) {
                    assertTrue(assigned, () -> "AUTO has a powered clear bay and a checked reversible path, "
                            + "but still refuses the job: " + rig.drones.consoleReport(SHIP.ship()));
                }
                if (rig.drones.repairsCompleted() == 1 && (unit.state() == DroneState.DOCKED_IDLE
                        || unit.state() == DroneState.DOCKED_CHARGING)) {
                    assertTrue(assigned);
                    assertTrue(flew);
                    assertEquals(1, rig.drones.launches());
                    assertEquals(208, doors.launchMoves);
                    assertEquals(208, doors.recoveryMoves);
                    assertTrue(doors.recovered);
                    assertEquals(0, doors.stroke);
                    assertEquals(bay.dockPosition(), unit.pose());
                    assertEquals(PLATING, rig.blocks.cells.get(target));
                    assertTrue(rig.repairs.tasks(SHIP).isEmpty());
                    assertTrue(unit.batteryPercent() > 0);
                    assertEquals(0, unit.held());
                    assertEquals(0, rig.drones.lockerCount(SHIP.ship(), PLATING));
                    return;
                }
            }
        }
        throw new AssertionError("automatic physical launch, paid repair and recovery did not finish: "
                + rig.drones.consoleReport(SHIP.ship()));
    }

    private static DroneNavigator.Plan finish(DroneNavigator navigator, DroneNavigator.Request request, long tick) {
        for (long now = tick; now < tick + 500; now++) {
            DroneNavigator.Plan result = navigator.plan(request, new TickStamp(now));
            assertTrue(navigator.used(request.ship()) <= DroneNavigator.SHIP_NODES_PER_TICK);
            assertTrue(navigator.serverUsed() <= DroneNavigator.SERVER_NODES_PER_TICK);
            if (!(result instanceof DroneNavigator.Plan.Pending)) {
                return result;
            }
        }
        throw new AssertionError("bounded prospective return did not complete: " + navigator.diagnostics(request));
    }

    private static void writeRetask(PrintWriter out, DroneRig rig, MechanicalBay doors) {
        var report = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().get(0);
        DroneView unit = report.drone();
        long battery = rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().get(0).battery();
        String route = report.navigation().route().stream().map(p -> p.x() + ":" + p.y() + ":" + p.z())
                .collect(Collectors.joining(";"));
        out.println(rig.now().tick() + "," + unit.state() + "," + unit.pose().x() + "," + unit.pose().y()
                + "," + unit.pose().z() + "," + battery + "," + unit.batteryPercent() + "," + unit.health()
                + "," + unit.fault().map(Enum::name).orElse("") + "," + report.navigation().status() + ","
                + unit.task().map(task -> Long.toString(task.value())).orElse("") + ","
                + rig.drones.repairsCompleted() + "," + rig.repairs.tasks(SHIP).size() + "," + unit.held() + ","
                + rig.drones.lockerCount(SHIP.ship(), PLATING) + "," + doors.stroke + "," + doors.recoveryMoves
                + "," + route);
    }

    private static void write(PrintWriter out, DroneRig rig, MechanicalBay doors) {
        var report = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().get(0);
        DroneView unit = report.drone();
        var navigation = report.navigation();
        long battery = rig.drones.snapshot(SHIP.ship()).orElseThrow().drones().get(0).battery();
        String route = navigation.route().stream().map(p -> p.x() + ":" + p.y() + ":" + p.z())
                .collect(Collectors.joining(";"));
        out.println(rig.now().tick() + "," + unit.state() + "," + unit.pose().x() + "," + unit.pose().y()
                + "," + unit.pose().z() + "," + battery + "," + unit.batteryPercent() + "," + unit.health()
                + "," + unit.fault().map(Enum::name).orElse("") + "," + navigation.status() + ","
                + navigation.waitingTicks() + "," + navigation.replans() + "," + navigation.returnTicks()
                + "," + route + "," + doors.stroke + "," + doors.recoveryMoves + ","
                + rig.drones.holdCount(unit.id(), PLATING) + "," + rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    /** Real reversible Bastion travel; no pressure delay is present in this endpoint-only isolation. */
    private static final class MechanicalBay implements DroneBayDoorPort {
        int stroke;
        int recoveryMoves;
        int launchMoves;
        boolean recovered;

        MechanicalBay(DroneBaySite bay) {
            stroke = DroneBayTravel.end(bay);
        }

        @Override
        public boolean open(ShipKey ship, DroneBaySite bay) {
            return true;
        }

        @Override
        public void close(ShipKey ship, DroneBaySite bay) {
        }

        @Override
        public Step move(ShipKey ship, DroneBaySite bay, Intent intent, ModelPoint position, TickStamp now) {
            if (intent == Intent.HOLD) {
                return new Step(position, false, null);
            }
            boolean outward = intent == Intent.LAUNCH || intent == Intent.EMPTY;
            int before = stroke;
            stroke = outward ? Math.min(DroneBayTravel.end(bay), stroke + 1) : Math.max(0, stroke - 1);
            if (intent == Intent.LAUNCH && before < DroneBayTravel.end(bay)) {
                launchMoves++;
            }
            if (intent == Intent.RECOVER && before > 0) {
                recoveryMoves++;
                recovered |= stroke == 0;
            }
            ModelPoint next = intent == Intent.LAUNCH || intent == Intent.RECOVER
                    ? DroneBayTravel.at(bay, stroke).drone() : position;
            return new Step(next, outward ? stroke == DroneBayTravel.end(bay) : stroke == 0, null);
        }
    }
}
