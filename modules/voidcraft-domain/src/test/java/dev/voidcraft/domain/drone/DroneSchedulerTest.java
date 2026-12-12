package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.CAPITAL_ARMOR;
import static dev.voidcraft.domain.drone.DroneRig.CONDUIT;
import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static dev.voidcraft.domain.drone.DroneRig.WALL_PANEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.drone.RepairPriorityTier;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec sections 12 and 13: one bounded scheduler per ship, priority tiers, launch rules and policies. */
class DroneSchedulerTest {


    /** Bastion's six bays: three LIGHT, two STANDARD, one CAPITAL; every drone charged. */
    private static List<DroneId> bastion(DroneRig rig) {
        List<dev.voidcraft.model.drone.DroneBaySite> bays = new ArrayList<>();
        ComponentGrade[] grades = {ComponentGrade.LIGHT, ComponentGrade.LIGHT, ComponentGrade.LIGHT,
            ComponentGrade.STANDARD, ComponentGrade.STANDARD, ComponentGrade.CAPITAL};
        for (int i = 0; i < grades.length; i++) {
            bays.add(DroneRig.bay(i + 1, grades[i], i * 3));
        }
        rig.fit(bays, 1888);
        List<DroneId> ids = new ArrayList<>();
        for (int i = 0; i < grades.length; i++) {
            ids.add(rig.drones.commission(SHIP.ship(), new DroneBayId(i + 1), grades[i], "B-" + (i + 1), true));
        }
        rig.drones.stock(SHIP.ship(), PLATING, 200);
        rig.drones.stock(SHIP.ship(), CAPITAL_ARMOR, 20);
        rig.drones.stock(SHIP.ship(), CONDUIT, 20);
        return ids;
    }

    /** Drones sent: powering up in the cradle, or out of the bay. */
    private static long away(DroneRig rig) {
        return rig.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .filter(d -> d.state().away() || d.state() == DroneState.POWERING_UP
                        || d.state() == DroneState.PREFLIGHT)
                .count();
    }

    private static DroneView view(DroneRig rig, DroneId id) {
        return rig.drones.drone(id).orElseThrow();
    }

    @Test
    void poweredBayTakesTaskWhenFirstDockedCandidateLosesFeed() {
        DroneRig rig = new DroneRig();
        var first = DroneRig.bay(1, ComponentGrade.STANDARD, 0);
        var second = DroneRig.bay(2, ComponentGrade.STANDARD, 4);
        rig.fit(List.of(first, second), 128);
        var unpowered = rig.drones.commission(SHIP.ship(), first.id(), ComponentGrade.STANDARD, "A", true);
        var ready = rig.drones.commission(SHIP.ship(), second.id(), ComponentGrade.STANDARD, "B", true);
        rig.power.unpoweredBay = first.id();
        rig.stockLocker(PLATING, 2);
        RepairTask task = rig.destroy(PLATING, new BlockCell(-12, 0, 5));

        rig.step();
        assertEquals(Optional.of(DroneFaultCode.NO_POWER), view(rig, unpowered).fault());
        assertTrue(view(rig, unpowered).task().isEmpty());
        assertEquals(Optional.of(task.id()), view(rig, ready).task());
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));

        rig.power.unpoweredBay = null;
        rig.step();
        assertTrue(view(rig, unpowered).fault().isEmpty());
    }

    @Test
    void freeStandardTakesTaskAfterLightRefusesReturnReserve() {
        DroneRig rig = new DroneRig();
        var light = DroneRig.bay(1, ComponentGrade.LIGHT, 0);
        var standard = DroneRig.bay(2, ComponentGrade.STANDARD, 4);
        rig.fit(List.of(light, standard), 128);
        DroneId low = rig.drones.commission(SHIP.ship(), light.id(), ComponentGrade.LIGHT, "L", false);
        DroneId ready = rig.drones.commission(SHIP.ship(), standard.id(), ComponentGrade.STANDARD, "S", true);
        rig.stockLocker(PLATING, 2);
        RepairTask task = rig.destroy(PLATING, new BlockCell(12, 0, 5));
        rig.step();
        assertEquals(Optional.of(DroneFaultCode.BATTERY_LOW), view(rig, low).fault());
        assertEquals(Optional.of(task.id()), view(rig, ready).task());
        assertEquals(1, rig.drones.launches());
        assertEquals(1, rig.drones.lockerCount(SHIP.ship(), PLATING));
    }

    @Test
    @DisplayName("one hull breach gets exactly one drone, the lowest grade that may do it, not a mass launch")
    void singleAssignment() {
        DroneRig rig = new DroneRig();
        List<DroneId> ids = bastion(rig);
        RepairTask task = rig.destroy(PLATING, new BlockCell(4, 0, 8));
        rig.step();
        assertEquals(1, away(rig));
        assertEquals(Optional.of(task.id()), view(rig, ids.get(1)).task(),
                "the nearest equally charged LIGHT is the cheapest qualified drone");
        rig.run(40);
        assertEquals(1, away(rig), "no second drone is sent to a task already taken");
        assertEquals(1, rig.drones.launches());
    }

    @Test
    @DisplayName("capital armour only ever goes to the CAPITAL drone, and a LIGHT drone cannot be ordered onto it")
    void gradeRule() {
        DroneRig rig = new DroneRig();
        List<DroneId> ids = bastion(rig);
        RepairTask task = rig.destroy(CAPITAL_ARMOR, new BlockCell(4, 0, 8));
        rig.step();
        assertEquals(1, away(rig));
        assertEquals(Optional.of(task.id()), view(rig, ids.get(5)).task());
        assertEquals(Optional.of(DroneFaultCode.GRADE_TOO_LOW),
                rig.drones.command(SHIP.ship(), new DroneCommand.AssignTask(ids.get(0), task.id())));
    }

    @Test
    @DisplayName("minor work waits for a backlog: below the launch weight nothing flies until four tasks queue")
    void minorWorkWaitsForBacklog() {
        DroneRig rig = new DroneRig();
        bastion(rig);
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(),
                new DroneCommand.SetBehavior(DronePolicy.NORMAL, 3, 4, 25)));
        for (int i = 0; i < 3; i++) {
            rig.destroy(WALL_PANEL, new BlockCell(4 + i, 0, 8));
        }
        rig.run(60);
        assertEquals(0, away(rig), "three tier-5 tasks under weight 3 launch nothing");
        rig.destroy(WALL_PANEL, new BlockCell(8, 0, 8));
        rig.step();
        assertTrue(away(rig) >= 1, "the fourth queued task trips the backlog rule");
        assertTrue(away(rig) <= 4, "never more drones than tasks");
    }

    @Test
    @DisplayName("SAFE holds every drone under fire; NORMAL flies tiers 1-3 only; EMERGENCY flies everything")
    void policiesUnderFire() {
        DroneRig safe = new DroneRig();
        bastion(safe);
        safe.hostile[0] = true;
        safe.drones.command(SHIP.ship(), new DroneCommand.SetBehavior(DronePolicy.SAFE, 1, 4, 25));
        safe.destroy(PLATING, new BlockCell(4, 0, 8));
        safe.run(40);
        assertEquals(0, away(safe));

        DroneRig normal = new DroneRig();
        bastion(normal);
        normal.hostile[0] = true;
        normal.drones.command(SHIP.ship(), new DroneCommand.SetBehavior(DronePolicy.NORMAL, 1, 4, 25));
        RepairTask panel = normal.destroy(WALL_PANEL, new BlockCell(4, 0, 8));
        normal.run(40);
        assertEquals(0, away(normal), "a tier-5 task is not worth flying under fire on NORMAL");
        normal.destroy(CONDUIT, new BlockCell(6, 0, 8));
        normal.step();
        assertEquals(1, away(normal), "critical power is");
        assertTrue(normal.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .noneMatch(d -> d.task().equals(Optional.of(panel.id()))));

        DroneRig emergency = new DroneRig();
        bastion(emergency);
        emergency.hostile[0] = true;
        emergency.drones.command(SHIP.ship(), new DroneCommand.SetBehavior(DronePolicy.EMERGENCY, 1, 4, 25));
        emergency.destroy(WALL_PANEL, new BlockCell(4, 0, 8));
        emergency.step();
        assertEquals(1, away(emergency));
    }

    @Test
    @DisplayName("tiers: skin is tier 1, conduit 2, coolant 3, other structure 5; the priority mask filters them")
    void tiersAndMask() {
        DroneRig rig = new DroneRig();
        bastion(rig);
        DroneTaskTiers tiers = new DroneTaskTiers(key -> Optional.empty());
        assertEquals(RepairPriorityTier.HULL_BREACH_ATMOSPHERE,
                tiers.tierOf(rig.destroy(PLATING, new BlockCell(1, 0, 9))));
        assertEquals(RepairPriorityTier.CRITICAL_POWER, tiers.tierOf(rig.destroy(CONDUIT, new BlockCell(2, 0, 9))));
        assertEquals(RepairPriorityTier.LIFE_SUPPORT_COOLING,
                tiers.tierOf(rig.destroy(DroneRig.COOLANT, new BlockCell(3, 0, 9))));
        assertEquals(RepairPriorityTier.OTHER_STRUCTURAL,
                tiers.tierOf(rig.destroy(WALL_PANEL, new BlockCell(4, 0, 9))));

        DroneRig masked = new DroneRig();
        bastion(masked);
        masked.drones.command(SHIP.ship(), new DroneCommand.SetPriority(RepairPriorityTier.CRITICAL_POWER.bit()));
        masked.destroy(PLATING, new BlockCell(4, 0, 8));
        masked.run(30);
        assertEquals(0, away(masked), "a tier outside the mask is left to the crew");
        masked.destroy(CONDUIT, new BlockCell(6, 0, 8));
        masked.step();
        assertEquals(1, away(masked));
    }

    @Test
    @DisplayName("auto off: nothing launches by itself, but a manual launch and assignment still fly")
    void manualOnly() {
        DroneRig rig = new DroneRig();
        List<DroneId> ids = bastion(rig);
        rig.drones.command(SHIP.ship(), new DroneCommand.SetAuto(false));
        RepairTask task = rig.destroy(PLATING, new BlockCell(4, 0, 8));
        rig.run(30);
        assertEquals(0, away(rig));
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(),
                new DroneCommand.AssignTask(ids.get(3), task.id())));
        rig.step();
        assertEquals(Optional.of(task.id()), view(rig, ids.get(3)).task(), "the crew's choice, not the cheapest");
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(), new DroneCommand.Recall(ids.get(3))));
        rig.runUntil(() -> view(rig, ids.get(3)).state().docked(), 600);
        assertEquals(Optional.of(DroneFaultCode.NOT_AWAY),
                rig.drones.command(SHIP.ship(), new DroneCommand.Recall(ids.get(3))));
    }

    @Test
    @DisplayName("six drones and many tasks stay inside the per-ship navigation budget every tick")
    void boundedWork() {
        DroneRig rig = new DroneRig();
        bastion(rig);
        for (int i = 0; i < 30; i++) {
            rig.destroy(PLATING, new BlockCell(-15 + i, 1 + (i % 3), 9 + (i % 5)));
        }
        for (int t = 0; t < 400; t++) {
            long before = rig.navigator.nodesExpanded();
            rig.step();
            assertTrue(rig.navigator.nodesExpanded() - before <= DroneNavigator.SHIP_NODES_PER_TICK);
        }
        assertTrue(away(rig) <= 6);
        assertTrue(rig.drones.repairsCompleted() > 0);
    }
}
