package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.repair.RepairAccessPort;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0058: the roster admits its own crew to repair only their own ship, from their own locker,
 * and hands every other actor to the player ports untouched.
 */
class ScenarioCrewRosterTest {

    private static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    private static final ShipKey RESOLUTE = new ShipKey(1L);
    private static final ShipKey RAIDER = new ShipKey(2L);
    private static final ActorKey CONTROLLER = new ActorKey(7_000_000_000_000_000_001L);
    private static final ActorKey PLAYER = new ActorKey(42L);

    @Test
    void crewRepairOnlyTheShipTheyWereEnlistedAboard() {
        ScenarioCrewRoster roster = new ScenarioCrewRoster();
        List<ActorKey> askedPlayers = new ArrayList<>();
        RepairAccessPort players = (action, task) -> {
            askedPlayers.add(action.actor());
            return Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED);
        };
        RepairAccessPort access = roster.accessBefore(players);
        roster.enlist(CONTROLLER, RESOLUTE);

        assertEquals(Optional.empty(), access.validate(new RepairActionKey(CONTROLLER, 1L), task(RESOLUTE)));
        assertEquals(Optional.of(RepairFaultCode.ACTOR_UNAUTHORIZED),
                access.validate(new RepairActionKey(CONTROLLER, 2L), task(RAIDER)));
        assertTrue(askedPlayers.isEmpty(), "crew are never handed to the player port");

        access.validate(new RepairActionKey(PLAYER, 3L), task(RESOLUTE));
        assertEquals(List.of(PLAYER), askedPlayers);

        roster.discharge(CONTROLLER);
        access.validate(new RepairActionKey(CONTROLLER, 4L), task(RESOLUTE));
        assertEquals(List.of(PLAYER, CONTROLLER), askedPlayers, "a discharged crew member is nobody special");
        assertEquals(0, roster.size());
    }

    @Test
    void theLockerEscrowsConsumesAndRefundsExactlyOnce() {
        ScenarioCrewRoster roster = new ScenarioCrewRoster();
        List<String> playerCalls = new ArrayList<>();
        RepairInventoryPort players = new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial m) {
                playerCalls.add("reserve");
                return Optional.of(new RepairReservation(action));
            }

            @Override
            public void consume(RepairReservation reservation) {
                playerCalls.add("consume");
            }

            @Override
            public void refund(RepairReservation reservation) {
                playerCalls.add("refund");
            }
        };
        RepairInventoryPort inventory = roster.inventoryBefore(players);
        roster.enlist(CONTROLLER, RESOLUTE);
        roster.stock(CONTROLLER, PLATING, 2);
        RepairMaterial one = new RepairMaterial(PLATING, 1);

        RepairActionKey first = new RepairActionKey(CONTROLLER, 1L);
        RepairReservation held = inventory.reserve(first, RepairTools.HULL_SEALER, one).orElseThrow();
        assertTrue(inventory.reserve(first, RepairTools.HULL_SEALER, one).isEmpty(), "one reservation per action");
        assertEquals(1, roster.held(CONTROLLER, PLATING));
        inventory.refund(held);
        inventory.refund(held);
        assertEquals(2, roster.held(CONTROLLER, PLATING), "a refund returns the material once");

        RepairActionKey second = new RepairActionKey(CONTROLLER, 2L);
        inventory.consume(inventory.reserve(second, RepairTools.HULL_SEALER, one).orElseThrow());
        inventory.consume(new RepairReservation(second));
        assertEquals(1, roster.consumed());
        assertEquals(1, roster.refunded());
        assertEquals(1, roster.held(CONTROLLER, PLATING));
        assertTrue(inventory.reserve(new RepairActionKey(CONTROLLER, 3L), RepairTools.HULL_SEALER,
                new RepairMaterial(PLATING, 2)).isEmpty(), "an empty locker refuses");
        assertTrue(playerCalls.isEmpty(), "crew material never touches a player's inventory");

        inventory.consume(inventory.reserve(new RepairActionKey(PLAYER, 4L), RepairTools.HULL_SEALER, one)
                .orElseThrow());
        assertEquals(List.of("reserve", "consume"), playerCalls);
    }

    private static RepairTask task(ShipKey ship) {
        return new RepairTask(
                new RepairTaskId(1L),
                new ShipHandle(ship, ShipEpoch.INITIAL),
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(new BlockCell(0, 0, 0)),
                new RepairRecipe(RepairKind.HULL_SEAL, RepairTools.HULL_SEALER, new RepairMaterial(PLATING, 1), 3,
                        PLATING),
                PLATING,
                "damage:1");
    }

    @Test
    void aMultiMaterialRecipeIsEscrowedFromTheLockerAllOrNothing() {
        ScenarioCrewRoster roster = new ScenarioCrewRoster();
        RepairInventoryPort port = roster.inventoryBefore(new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial m) {
                throw new AssertionError("crew never reach the player port");
            }

            @Override
            public void consume(RepairReservation reservation) {
            }

            @Override
            public void refund(RepairReservation reservation) {
            }
        });
        roster.enlist(CONTROLLER, RESOLUTE);
        BlockTypeId parts = new BlockTypeId("voidcraft", "component_parts");
        BlockTypeId conduit = new BlockTypeId("voidcraft", "power_conduit");
        List<RepairMaterial> recipe = List.of(new RepairMaterial(parts, 4), new RepairMaterial(conduit, 2));
        roster.stock(CONTROLLER, parts, 4);
        roster.stock(CONTROLLER, conduit, 1);

        assertTrue(port.reserve(new RepairActionKey(CONTROLLER, 1L), RepairTools.HULL_SEALER, recipe).isEmpty());
        assertEquals(4, roster.held(CONTROLLER, parts), "a short locker moves nothing");

        roster.stock(CONTROLLER, conduit, 1);
        RepairReservation held = port.reserve(new RepairActionKey(CONTROLLER, 2L), RepairTools.HULL_SEALER, recipe)
                .orElseThrow();
        assertEquals(0, roster.held(CONTROLLER, parts));
        assertEquals(0, roster.held(CONTROLLER, conduit));
        port.refund(held);
        port.refund(held);
        assertEquals(4, roster.held(CONTROLLER, parts), "refunded once, every material");
        assertEquals(2, roster.held(CONTROLLER, conduit));
    }
}
