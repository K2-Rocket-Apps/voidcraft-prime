package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.CAPITAL_ARMOR;
import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Drones share the crew's repair capability: same access rules, same inventory contract, never a bypass. */
class DroneRepairPortsContractTest {

    private static RepairAccessPort access(DroneRig rig, Optional<RepairFaultCode> players, List<String> calls) {
        return new DroneActorRoster(rig.drones).accessBefore((a, t) -> {
            calls.add("ship");
            return rig.shipRuleAnswer.get();
        }, (a, t) -> {
            calls.add("player");
            return players;
        });
    }

    @Test
    @DisplayName("a non-drone actor goes straight to the player chain; a drone never does")
    void routing() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.CAPITAL, 0)), 432);
        DroneId drone = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.CAPITAL, "C", true);
        RepairTask task = rig.destroy(PLATING, new BlockCell(3, 0, 6));
        List<String> calls = new ArrayList<>();
        RepairAccessPort port = access(rig, Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED), calls);

        assertEquals(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED),
                port.validate(new RepairActionKey(new ActorKey(42L), 1L), task));
        assertEquals(List.of("player"), calls);
        calls.clear();
        assertEquals(Optional.of(RepairFaultCode.INTERRUPTED),
                port.validate(new RepairActionKey(drone.actor(), 1L), task), "a docked drone is not at work");
        assertEquals(List.of(), calls, "the drone's own rule refused first");
        DroneId stranger = DroneId.of(SHIP.ship(), 9);
        assertEquals(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED),
                port.validate(new RepairActionKey(stranger.actor(), 1L), task), "an unknown drone is nobody");
        assertEquals(List.of(), calls);
    }

    @Test
    @DisplayName("a working drone still answers to the ship rule (match sides, ownership) and to no other ship")
    void shipRuleAlwaysApplies() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        DroneId drone = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "L", true);
        rig.stockLocker(PLATING, 5);
        RepairTask task = rig.destroy(PLATING, new BlockCell(3, 0, 6));
        rig.runUntil(() -> rig.drones.drone(drone).orElseThrow().state() == DroneState.SCANNING, 400);
        rig.shipRuleAnswer.set(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED));
        rig.run(60);
        assertTrue(!rig.blocks.cells.containsKey(new BlockCell(3, 0, 6)), "the ship rule's refusal holds");
        assertTrue(rig.playerPortCalls.isEmpty());
        assertTrue(!rig.shipRuleCalls.isEmpty(), "the drone's start was put to the ship rule");
        assertTrue(rig.drones.holdCount(drone, PLATING) >= 1, "a refused start keeps the plating in the hold");

        RepairTask foreign = new RepairTask(task.id(), DroneRig.OTHER, task.kind(), task.target(), task.recipe(),
                task.replacement(), task.causeRef());
        assertEquals(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED),
                rig.drones.validate(drone, new RepairActionKey(drone.actor(), 1L), foreign));
    }

    @Test
    @DisplayName("a LIGHT drone is refused capital work by the repair system itself, not only by the scheduler")
    void gradeEnforcedAtValidation() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        DroneId drone = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "L", true);
        RepairTask task = rig.destroy(CAPITAL_ARMOR, new BlockCell(3, 0, 6));
        assertEquals(Optional.of(RepairFaultCode.GRADE_TOO_LOW),
                rig.drones.validate(drone, new RepairActionKey(drone.actor(), 1L), task));
    }

    @Test
    @DisplayName("drone inventory: reserve is all or nothing, consume and refund each happen at most once")
    void inventoryContract() {
        DroneRig rig = new DroneRig();
        rig.fit(List.of(DroneRig.bay(1, ComponentGrade.LIGHT, 0)), 236);
        DroneId drone = rig.drones.commission(SHIP.ship(), new DroneBayId(1), ComponentGrade.LIGHT, "L", true);
        rig.drones.install(withHold(rig, drone, List.of(new RepairMaterial(PLATING, 2))));
        List<String> next = new ArrayList<>();
        RepairInventoryPort port = new DroneRepairInventory(rig.drones).inventoryBefore(new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey a, dev.voidcraft.model.repair.RepairToolId t,
                    RepairMaterial m) {
                next.add("reserve");
                return Optional.empty();
            }

            @Override
            public void consume(RepairReservation r) {
                next.add("consume");
            }

            @Override
            public void refund(RepairReservation r) {
                next.add("refund");
            }
        });
        RepairActionKey a = new RepairActionKey(drone.actor(), 1L);
        assertEquals(Optional.empty(), port.reserve(a, RepairTools.HULL_SEALER,
                List.of(new RepairMaterial(PLATING, 2), new RepairMaterial(DroneRig.PARTS, 1))));
        assertEquals(2, rig.drones.holdCount(drone, PLATING), "all or nothing");
        RepairReservation held = port.reserve(a, RepairTools.HULL_SEALER, new RepairMaterial(PLATING, 1)).get();
        assertEquals(Optional.empty(), port.reserve(new RepairActionKey(drone.actor(), 2L), RepairTools.HULL_SEALER,
                new RepairMaterial(PLATING, 1)), "one escrow per drone at a time");
        assertEquals(1, rig.drones.holdCount(drone, PLATING));
        port.refund(held);
        port.refund(held);
        assertEquals(2, rig.drones.holdCount(drone, PLATING), "refunded exactly once");
        RepairReservation spent = port.reserve(a, RepairTools.HULL_SEALER, new RepairMaterial(PLATING, 1)).get();
        port.consume(spent);
        port.refund(spent);
        port.consume(spent);
        assertEquals(1, rig.drones.holdCount(drone, PLATING), "a consumed reservation never comes back");
        assertTrue(next.isEmpty(), "a drone's reservation never touches a player's inventory");
        port.reserve(new RepairActionKey(new ActorKey(5L), 1L), RepairTools.HULL_SEALER,
                new RepairMaterial(PLATING, 1));
        assertEquals(List.of("reserve"), next);
    }

    static dev.voidcraft.model.drone.DroneFleetSnapshot withHold(DroneRig rig, DroneId id,
            List<RepairMaterial> hold) {
        var fleet = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<dev.voidcraft.model.drone.DroneSnapshot> drones = new ArrayList<>();
        for (var d : fleet.drones()) {
            drones.add(!d.id().equals(id) ? d : new dev.voidcraft.model.drone.DroneSnapshot(d.id(), d.bay(),
                    d.grade(), d.designation(), DroneState.HOLDING, d.health(), d.battery(),
                    new dev.voidcraft.model.space.ModelPoint(0.5, 0.5, 4.5), hold, List.of(), false));
        }
        return new dev.voidcraft.model.drone.DroneFleetSnapshot(fleet.ship(), fleet.behavior(), fleet.locker(),
                fleet.lockerCapacity(), fleet.bays(), drones, fleet.nextActionSequence());
    }
}
