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
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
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
