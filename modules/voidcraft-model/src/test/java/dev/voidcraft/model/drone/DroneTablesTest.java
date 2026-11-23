package dev.voidcraft.model.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Spec sections 6, 11 and 13 tuning tables, checked against the numbers the spec prints. */
class DroneTablesTest {

    private static RepairMaterial m(String path, int count) {
        return new RepairMaterial(new BlockTypeId("voidcraft", path), count);
    }

    @Test
    @DisplayName("class table: hull 60/100/250, hold 12/24/48, battery 180/240/300 s, recharge 45/60/90 s")
    void classTable() {
        DroneClass light = DroneClass.of(ComponentGrade.LIGHT);
        DroneClass standard = DroneClass.of(ComponentGrade.STANDARD);
        DroneClass capital = DroneClass.of(ComponentGrade.CAPITAL);
        assertEquals(List.of(60, 100, 250), List.of(light.maxHealth(), standard.maxHealth(), capital.maxHealth()));
        assertEquals(List.of(12, 24, 48), List.of(light.holdCapacity(), standard.holdCapacity(),
                capital.holdCapacity()));
        assertEquals(List.of(3600, 4800, 6000), List.of(light.batteryTicks(), standard.batteryTicks(),
                capital.batteryTicks()));
        assertEquals(List.of(900, 1200, 1800), List.of(light.rechargeTicks(), standard.rechargeTicks(),
                capital.rechargeTicks()));
        assertEquals(List.of(6, 5, 4), List.of(light.cruiseBlocksPerSecond(), standard.cruiseBlocksPerSecond(),
                capital.cruiseBlocksPerSecond()));
        assertEquals(List.of(6, 10, 20), List.of(light.chargingWatts(), standard.chargingWatts(),
                capital.chargingWatts()));
        assertEquals(List.of(1200, 2400, 4800), List.of(light.fabricationTicks(), standard.fabricationTicks(),
                capital.fabricationTicks()));
        for (DroneClass c : List.of(light, standard, capital)) {
            assertEquals(c.batteryTicks(), c.batteryCapacity() / c.flightDrainPerTick(), "endurance in ticks");
            assertEquals(c.rechargeTicks(), c.batteryCapacity() / c.chargePerTick(), "recharge in ticks");
            assertEquals(c.cruiseBlocksPerSecond() / 20.0, c.blocksPerTick(false), 1e-9);
            assertEquals(c.blocksPerTick(false) / 2, c.blocksPerTick(true), 1e-9);
        }
    }

    @Test
    @DisplayName("servicing: ceil(HP/25) parts, ceil(HP/50) plating, 2 s per 10 HP")
    void servicing() {
        DroneServicingCost one = DroneServicingCost.restoring(1);
        assertEquals(List.of(m("component_parts", 1), m("hull_plating", 1)), one.materials());
        assertEquals(40, one.ticks());
        DroneServicingCost capital = DroneServicingCost.restoring(250);
        assertEquals(List.of(m("component_parts", 10), m("hull_plating", 5)), capital.materials());
        assertEquals(25 * 40, capital.ticks());
        assertEquals(List.of(m("component_parts", 2), m("hull_plating", 1)), DroneServicingCost.restoring(26)
                .materials());
        assertThrows(IllegalArgumentException.class, () -> DroneServicingCost.restoring(0));
    }

    @Test
    @DisplayName("fabrication bills: capital drones take capital plate and armour, never basic plating")
    void fabricationBills() {
        assertEquals(List.of(m("component_parts", 8), m("console_parts", 4), m("power_conduit", 4),
                m("hull_plating", 6)), DroneFabricationRecipe.of(ComponentGrade.LIGHT).materials());
        List<RepairMaterial> capital = DroneFabricationRecipe.of(ComponentGrade.CAPITAL).materials();
        assertTrue(capital.contains(m("capital_hull_plate", 16)));
        assertTrue(capital.contains(m("capital_armor", 8)));
        assertTrue(capital.stream().noneMatch(x -> x.type().path().equals("hull_plating")));
        assertEquals(2400, DroneFabricationRecipe.of(ComponentGrade.STANDARD).ticks());
    }

    @Test
    @DisplayName("drone ids are ship * 16 + slot and their actor keys sit in their own range")
    void ids() {
        DroneId id = DroneId.of(new ShipKey(123L), 5);
        assertEquals(new ShipKey(123L), id.ship());
        assertEquals(5, id.slot());
        assertEquals(Optional.of(id), DroneId.ofActor(id.actor()));
        assertEquals(Optional.empty(), DroneId.ofActor(new ActorKey(42L)), "a player is not a drone");
        assertEquals(Optional.empty(), DroneId.ofActor(new ActorKey(7_000_000_000_000_000_001L)), "crew range");
        assertThrows(IllegalArgumentException.class, () -> DroneId.of(new ShipKey(1L), 0));
        assertThrows(IllegalArgumentException.class, () -> DroneId.of(new ShipKey(1L), 16));
    }

    @Test
    @DisplayName("policies: SAFE never flies under fire, NORMAL flies tiers 1-3, EMERGENCY everything; peace flies all")
    void policies() {
        for (RepairPriorityTier tier : RepairPriorityTier.values()) {
            for (DronePolicy policy : DronePolicy.values()) {
                assertTrue(policy.permits(tier, false), policy + " " + tier + " in peace");
            }
            assertFalse(DronePolicy.SAFE.permits(tier, true));
            assertTrue(DronePolicy.EMERGENCY.permits(tier, true));
            assertEquals(tier.rank() <= 3, DronePolicy.NORMAL.permits(tier, true), tier.toString());
            assertEquals(7 - tier.rank(), tier.weight());
        }
        assertEquals(10, DronePolicy.EMERGENCY.reservePercent(25), "emergency spends down to the hard reserve");
        assertEquals(25, DronePolicy.NORMAL.reservePercent(25));
    }

    @Test
    @DisplayName("behaviour settings are range-checked: weight 1..6, backlog 1..128, reserve 10..90, six-tier mask")
    void behaviourRanges() {
        assertTrue(DroneBehavior.valid(RepairPriorityTier.ALL_TIERS_MASK, 2, 4, 25));
        assertTrue(DroneBehavior.valid(0, 2, 4, 25), "an empty mask serves no tier");
        assertFalse(DroneBehavior.valid(1 << 6, 2, 4, 25), "no seventh tier");
        assertFalse(DroneBehavior.valid(RepairPriorityTier.ALL_TIERS_MASK, 7, 4, 25));
        assertFalse(DroneBehavior.valid(RepairPriorityTier.ALL_TIERS_MASK, 2, 129, 25));
        assertFalse(DroneBehavior.valid(RepairPriorityTier.ALL_TIERS_MASK, 2, 4, 9));
        assertTrue(DroneBehavior.DEFAULT.auto());
        assertFalse(DroneBehavior.DEFAULT.withTierMask(RepairPriorityTier.PROPULSION.bit())
                .serves(RepairPriorityTier.HULL_BREACH_ATMOSPHERE));
    }
}
