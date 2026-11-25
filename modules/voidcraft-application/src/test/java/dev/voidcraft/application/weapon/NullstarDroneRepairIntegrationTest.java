package dev.voidcraft.application.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.voidcraft.domain.drone.DroneActorRoster;
import dev.voidcraft.domain.drone.DroneAirspace;
import dev.voidcraft.domain.drone.DroneBayDoorPort;
import dev.voidcraft.domain.drone.DroneFleetBattleLock;
import dev.voidcraft.domain.drone.DroneNavigator;
import dev.voidcraft.domain.drone.DroneRepairBoard;
import dev.voidcraft.domain.drone.DroneRepairInventory;
import dev.voidcraft.domain.drone.DroneTaskTiers;
import dev.voidcraft.domain.drone.RepairDroneSystem;
import dev.voidcraft.domain.drone.RepairDroneTuning;
import dev.voidcraft.domain.drone.ShipCargoPort;
import dev.voidcraft.domain.drone.ShipDroneAirspace;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The production Nullstar, damage, task, navigation and repair chain over the fake Ship API. Bay power and an
 * open aperture are controlled ports; the real physical bay and preset Bastion are exercised by the live witness.
 */
class NullstarDroneRepairIntegrationTest {
    private static final BlockTypeId PLATE = NullstarShipHarness.CAPITAL_HULL_PLATE;

    @Test
    @DisplayName("Nullstar damage automatically launches a Capital drone under threat and restores actual plating")
    void nullstarDamageRepairsWithoutAnyDroneConsoleOrder() {
        NullstarShipHarness combat = new NullstarShipHarness();
        combat.world.sectionReads(true);
        Cargo cargo = new Cargo();
        cargo.stock.put(PLATE, 64);
        RepairSystem[] board = new RepairSystem[1];
        ShipDroneAirspace geometry = new ShipDroneAirspace(combat.world.directory(), combat.world.blocks(),
                (ship, from, to, body, now) -> DroneAirspace.Passage.OPEN);
        RepairDroneSystem drones = new RepairDroneSystem(RepairDroneTuning.defaults(),
                DroneRepairBoard.late(() -> board[0]),
                new DroneTaskTiers(key -> combat.registry.get(key).value().map(record -> record.typeId())),
                new DroneNavigator(geometry), (ship, bay, watts, tick) -> true, cargo,
                (ship, tick) -> true, DroneBayDoorPort.APERTURE,
                new DroneFleetBattleLock(new MatchSideRegistry()));
        RepairSystem repairs = new RepairSystem(RepairTuning.defaults(), combat.world.blocks(), combat.registry,
                new DroneActorRoster(drones).accessBefore((action, task) -> Optional.empty(),
                        (action, task) -> Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED)),
                new DroneRepairInventory(drones).inventoryBefore(noPlayerInventory()),
                Optional.empty(), Optional.empty(), Optional.empty(), combat.engine::nextBlockPlanId);
        board[0] = repairs;
        combat.engine.addCommitObserver(repairs);
        combat.engine.addCommitObserver(geometry);
        combat.engine.addCommitObserver(drones);
        combat.registry.addCommitListener(repairs);
        combat.world.blocks().addStructureListener(repairs);
        combat.world.blocks().addStructureListener(geometry);
        combat.world.lifecycle().addLifecycleListener(repairs);
        combat.world.lifecycle().addLifecycleListener(drones);

        BlockCell struck = new BlockCell(0, 0, 0);
        BlockCell adjacent = new BlockCell(0, 0, 1);
        ShipKey ship = combat.addShip(Map.of(struck, PLATE, adjacent, PLATE,
                new BlockCell(20, -5, 0), new BlockTypeId("minecraft", "bedrock")),
                new ModelPoint(0, 0, 0), new WorldPoint(1_000, 1_000, 1_000), Rotation.IDENTITY);
        DroneBaySite bay = new DroneBaySite(new DroneBayId(1), ComponentGrade.CAPITAL,
                new BlockCell(12, 0, 0), new BlockCell(12, 0, 3), Optional.empty());
        drones.fit(combat.handle(ship), List.of(bay), 128);
        DroneId drone = drones.commission(ship, bay.id(), ComponentGrade.CAPITAL, "Repair", true);
        assertEquals(DroneBehavior.DEFAULT, drones.fleet(ship).orElseThrow().behavior());
        assertEquals(0, drones.lockerCount(ship, PLATE), "all starting stock is in the ship cargo port");

        combat.beginTick();
        combat.detonate(new ProjectileKey(1), ComponentGrade.LIGHT,
                combat.toWorld(ship, new ModelPoint(-0.01, 0.5, 0.5)), new WorldVector(1.5, 0, 0),
                Optional.of(ship));
        combat.runUntilClosed(500);
        assertTrue(combat.destroyed(ship) > 0, "a real committed Nullstar hit removed plating");
        List<RepairTask> owed = repairs.tasks(combat.handle(ship));
        assertFalse(owed.isEmpty(), "the damage commit, without an explicit report call, creates repair orders");
        int bill = owed.stream().flatMap(task -> task.recipe().materials().stream())
                .filter(item -> item.type().equals(PLATE)).mapToInt(RepairMaterial::count).sum();
        assertTrue(bill > 0);
        boolean sawRepair = false;
        boolean finished = false;
        for (int tick = 0; tick < 8_000; tick++) {
            TickStamp now = combat.now();
            drones.tick(now);
            repairs.advance(now);
            combat.detonations.tick(now);
            combat.engine.resolveQueued();
            combat.engine.commitResolved();
            repairs.commit(now);
            combat.world.advanceTick();
            combat.beginTick();
            var view = drones.drone(drone).orElseThrow();
            sawRepair |= view.state() == DroneState.REPAIRING;
            if (repairs.tasks(combat.handle(ship)).isEmpty() && drones.repairsCompleted() == owed.size()
                    && (view.state() == DroneState.DOCKED_IDLE || view.state() == DroneState.DOCKED_CHARGING)
                    && view.pose().equals(bay.dockPosition()) && view.held() == 0 && view.fault().isEmpty()) {
                finished = true;
                break;
            }
        }
        assertTrue(finished, () -> "automatic mission did not finish: " + drones.drone(drone).orElseThrow());
        assertTrue(drones.launches() > 0, "default AUTO dispatch works while hostile evidence stays true");
        assertTrue(sawRepair, "the drone performed the production repair work state");
        assertEquals(PLATE, combat.world.placedBlocks(ship).get(struck));
        assertEquals(PLATE, combat.world.placedBlocks(ship).get(adjacent));
        assertEquals(owed.size(), drones.repairsCompleted());
        assertEquals(64 - bill, cargo.stock.getOrDefault(PLATE, 0) + drones.lockerCount(ship, PLATE)
                + drones.holdCount(drone, PLATE), "only the exact successful repair bill is consumed");
        assertTrue(cargo.withdrawn >= bill, "materials came from same-ship cargo through metered withdrawals");
    }

    private static RepairInventoryPort noPlayerInventory() {
        return new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial bill) {
                return fail("a drone must never reserve from the player inventory port");
            }

            @Override
            public void consume(RepairReservation reservation) {
                fail("a drone must never consume from the player inventory port");
            }

            @Override
            public void refund(RepairReservation reservation) {
                fail("a drone must never refund to the player inventory port");
            }
        };
    }

    private static final class Cargo implements ShipCargoPort {
        private final Map<BlockTypeId, Integer> stock = new HashMap<>();
        private int withdrawn;

        @Override
        public List<RepairMaterial> observedCargo(ShipKey ship) {
            return stock.entrySet().stream().filter(entry -> entry.getValue() > 0)
                    .map(entry -> new RepairMaterial(entry.getKey(), entry.getValue())).toList();
        }

        @Override
        public int withdraw(ShipKey ship, BlockTypeId type, int max) {
            int taken = Math.min(max, stock.getOrDefault(type, 0));
            stock.merge(type, -taken, Integer::sum);
            withdrawn += taken;
            return taken;
        }

        @Override
        public int deposit(ShipKey ship, BlockTypeId type, int count) {
            stock.merge(type, count, Integer::sum);
            return count;
        }
    }
}
