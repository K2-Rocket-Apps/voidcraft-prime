package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFabricationRecipe;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec section 13: Fleet Battle disables drones server-side from match staging until reset. */
class DroneFleetBattleLockTest {

    private static final BlockCell FAR = new BlockCell(6, 0, 10);

    private static DroneView view(DroneRig rig, DroneId id) {
        return rig.drones.drone(id).orElseThrow();
    }

    @Test
    @DisplayName("staging locks a repairing drone out the same tick: work stops, material refunds, it recalls")
    void stagingLocksDronesOut() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0), DroneRig.bay(2, ComponentGrade.LIGHT, 3)), 236);
        DroneId flyer = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "A", true);
        rig.drones.commission(SHIP.ship(), new DroneBayId(2), ComponentGrade.LIGHT, "B", false);
        rig.stockLocker(PLATING, 10);
        RepairTask task = rig.destroy(PLATING, FAR);
        rig.runUntil(() -> view(rig, flyer).state() == DroneState.REPAIRING, 400);
        int held = rig.drones.holdCount(flyer, PLATING);

        rig.takeIntoMatch();

        assertEquals(DroneState.EMERGENCY_RECALL, view(rig, flyer).state(), "before any further tick");
        assertEquals(Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED), view(rig, flyer).fault());
        assertEquals(held + 1, rig.drones.holdCount(flyer, PLATING), "the escrowed plating is back in the hold");
        assertTrue(rig.repairs.tasks(SHIP).stream().anyMatch(t -> t.id().equals(task.id())));
        assertTrue(rig.drones.fleet(SHIP.ship()).orElseThrow().fleetBattleLocked());
        for (DroneCommand command : List.of(new DroneCommand.Launch(flyer), new DroneCommand.RecallAll(),
                new DroneCommand.SetAuto(true), new DroneCommand.AssignTask(flyer, task.id()),
                new DroneCommand.Fabricate(new DroneBayId(2), ComponentGrade.LIGHT),
                new DroneCommand.Service(flyer))) {
            assertEquals(Optional.of(DroneFaultCode.DRONE_FLEET_BATTLE_DISABLED),
                    rig.drones.command(SHIP.ship(), command), command.toString());
        }
        RepairActionKey forged = new RepairActionKey(flyer.actor(), 999L);
        assertEquals(Optional.of(RepairFaultCode.DRONE_FLEET_BATTLE_DISABLED),
                rig.drones.validate(flyer, forged, task), "the repair system refuses a drone's action too");

        rig.runUntil(() -> view(rig, flyer).state().docked(), 600);
        rig.run(100);
        assertTrue(rig.drones.fleet(SHIP.ship()).orElseThrow().drones().stream()
                .allMatch(d -> d.state().docked()), "nothing launches while locked");
        assertEquals(1, rig.repairs.tasks(SHIP).size(), "the crew can still repair it by hand");

        rig.sides.clear();
        rig.runUntil(() -> rig.blocks.cells.containsKey(FAR), 800);
    }

    @Test
    @DisplayName("staging refunds a running fabrication order in full and clears pending cargo demand")
    void stagingRefundsFabrication() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        for (RepairMaterial m : DroneFabricationRecipe.of(ComponentGrade.LIGHT).materials()) {
            rig.stockLocker(m.type(), m.count());
        }
        assertEquals(Optional.empty(), rig.drones.command(SHIP.ship(),
                new DroneCommand.Fabricate(new DroneBayId(1), ComponentGrade.LIGHT)));
        rig.run(50);
        rig.cargo.put(SHIP.ship(), PLATING, 30);
        rig.takeIntoMatch();
        for (RepairMaterial m : DroneFabricationRecipe.of(ComponentGrade.LIGHT).materials()) {
            assertEquals(m.count(), rig.drones.lockerCount(SHIP.ship(), m.type()));
        }
        assertTrue(rig.drones.fleet(SHIP.ship()).orElseThrow().fabrication().isEmpty());
        rig.run(1500);
        assertEquals(0, rig.drones.fabricatedCount());
        assertEquals(30, rig.cargo.count(SHIP.ship(), PLATING), "no resupply during a locked match");
    }

    @Test
    @DisplayName("the registry tells listeners on a new side assignment and on reset, never on a repeat")
    void registryNotifies() {
        dev.voidcraft.domain.match.MatchSideRegistry sides = new dev.voidcraft.domain.match.MatchSideRegistry();
        java.util.List<String> heard = new java.util.ArrayList<>();
        sides.addListener(new dev.voidcraft.domain.match.MatchSideListener() {
            @Override
            public void onShipSided(dev.voidcraft.model.ship.ShipKey ship) {
                heard.add("sided " + ship.value());
            }

            @Override
            public void onSidesCleared(java.util.Set<dev.voidcraft.model.ship.ShipKey> released) {
                heard.add("cleared " + released.size());
            }
        });
        sides.assignShip(SHIP.ship(), new dev.voidcraft.domain.match.SideId("blue"));
        sides.assignShip(SHIP.ship(), new dev.voidcraft.domain.match.SideId("blue"));
        sides.assignShip(DroneRig.OTHER.ship(), new dev.voidcraft.domain.match.SideId("red"));
        sides.clear();
        sides.clear();
        assertEquals(List.of("sided 7", "sided 8", "cleared 2"), heard);
    }
}
