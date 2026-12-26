package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068: the repair system learns about damage no damage plan describes — a registry update with
 * cause {@code DAMAGE}, as reactor heat, emitter overload, weapon overheat and fire write — and about
 * blocks a fire burned through, and it drops work no longer owed.
 */
class RepairDamageListenerTest {

    private static final ShipHandle BEFORE = new ShipHandle(new ShipKey(7L), new ShipEpoch(2L));
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(3L));
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");

    @Test
    @DisplayName("component damage outside the damage engine is owed a repair, once, and not after it heals")
    void componentDamageFromAnyPathIsOwedARepair() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(4, 1, 0);
        rig.blocks.place(cell, HULL);
        ComponentRecord consumer = rig.register(cell);
        rig.damage(consumer, 40, ComponentOperatingState.DEGRADED);
        rig.repairs.settle(new TickStamp(5L));
        assertEquals(List.of(RepairKind.COMPONENT), kinds(rig));

        // Hit again: still one work order, and it names the component where it is.
        rig.damage(rig.current(consumer), 20, ComponentOperatingState.DEGRADED);
        rig.repairs.settle(new TickStamp(6L));
        assertEquals(1, rig.repairs.tasks(SHIP).size());

        // Healed by some other path: the order is dropped.
        ComponentRecord now = rig.current(consumer);
        rig.registry.update(now.key(), SHIP.ship(), now.revision(), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, now.extension(), ComponentCause.REPAIR, new TickStamp(7L))
                .orElseThrow();
        rig.repairs.settle(new TickStamp(7L));
        assertTrue(rig.repairs.tasks(SHIP).isEmpty(), rig.repairs.tasks(SHIP).toString());
    }

    @Test
    @DisplayName("a component whose block went with it is rebuilt as a block, not repaired as a component")
    void destroyedWithItsBlockIsNotAComponentTask() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(5, 1, 0);
        ComponentRecord consumer = rig.register(cell);
        rig.damage(consumer, 0, ComponentOperatingState.DESTROYED);
        rig.repairs.settle(new TickStamp(5L));
        assertTrue(rig.repairs.tasks(SHIP).isEmpty(), "the block is gone: no component task on thin air");
    }

    @Test
    @DisplayName("nor when water has run into the hole it left")
    void destroyedInAFloodedCellIsNotAComponentTask() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(5, 1, 0);
        rig.blocks.place(cell, new BlockTypeId("minecraft", "water"));
        ComponentRecord consumer = rig.register(cell);
        rig.damage(consumer, 0, ComponentOperatingState.DESTROYED);
        rig.repairs.settle(new TickStamp(5L));
        assertTrue(rig.repairs.tasks(SHIP).isEmpty(), "no component stands in the water: " + rig.repairs.tasks(SHIP));
    }

    @Test
    @DisplayName("a removed component's work order goes with it")
    void removalDropsTheTask() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(6, 1, 0);
        rig.blocks.place(cell, HULL);
        ComponentRecord consumer = rig.register(cell);
        rig.damage(consumer, 30, ComponentOperatingState.DEGRADED);
        rig.repairs.settle(new TickStamp(5L));
        assertEquals(1, rig.repairs.tasks(SHIP).size());
        ComponentRecord now = rig.current(consumer);
        rig.registry.remove(now.key(), SHIP.ship(), now.revision(), ComponentCause.DISCOVERY, new TickStamp(6L))
                .orElseThrow();
        rig.repairs.settle(new TickStamp(6L));
        assertTrue(rig.repairs.tasks(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a block a fire burned through is owed a rebuild, and a hand rebuild ends the order")
    void burnedBlocksAreRebuiltAndHandRebuildsEndTheOrder() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(1, 0, 1);
        assertEquals(1, rig.repairs.reportDestroyedBlocks(SHIP, Map.of(cell, HULL), "hazard:fire", new TickStamp(4L)));
        assertEquals(List.of(cell), rig.repairs.destroyedBlockCells(SHIP.ship()));
        RepairTask task = rig.repairs.tasks(SHIP).get(0);
        assertEquals(RepairKind.HULL_SEAL, task.kind());
        assertEquals(HULL, task.replacement());

        // An emergency cable over the hole is not a rebuild...
        rig.blocks.place(cell, PowerTypes.EMERGENCY_CABLE_BLOCK);
        rig.repairs.onStructureChanged(new ShipStructureChange(SHIP, BlockRegion.of(cell),
                StructureChangeKind.BLOCKS_ADDED,
                new TickStamp(5L), Optional.empty()));
        rig.repairs.settle(new TickStamp(5L));
        assertEquals(1, rig.repairs.tasks(SHIP).size());
        // ...a plate put back by hand is.
        rig.blocks.place(cell, HULL);
        rig.repairs.onStructureChanged(new ShipStructureChange(SHIP, BlockRegion.of(cell),
                StructureChangeKind.BLOCKS_ADDED,
                new TickStamp(6L), Optional.empty()));
        rig.repairs.settle(new TickStamp(6L));
        assertTrue(rig.repairs.destroyedBlockCells(SHIP.ship()).isEmpty());
    }

    @Test
    @DisplayName("and the record of what was lost there goes with it, so discovery authors what stands there now")
    void aHandRebuildEndsTheRecordOfTheLoss() {
        Rig rig = new Rig();
        BlockCell cell = new BlockCell(5, 1, 0);
        BlockTypeId block = new BlockTypeId("voidcraft", "power_consumer");
        ComponentRecord consumer = rig.register(cell);
        rig.damage(consumer, 0, ComponentOperatingState.DESTROYED);
        rig.repairs.reportDestroyedBlocks(SHIP, Map.of(cell, block), "damage:test", new TickStamp(4L));
        rig.repairs.settle(new TickStamp(4L));
        assertEquals(1, rig.registry.recordsOf(SHIP.ship()).size(), "lost and owed: the record stays");

        rig.blocks.place(cell, block);
        rig.repairs.onStructureChanged(new ShipStructureChange(SHIP, BlockRegion.of(cell),
                StructureChangeKind.BLOCKS_ADDED, new TickStamp(5L), Optional.empty()));
        rig.repairs.settle(new TickStamp(5L));
        assertTrue(rig.repairs.tasks(SHIP).isEmpty(), "nothing is owed");
        assertEquals(List.of(), rig.registry.recordsOf(SHIP.ship()), "and nothing is destroyed any more");
    }

    private static List<RepairKind> kinds(Rig rig) {
        return rig.repairs.tasks(SHIP).stream().map(RepairTask::kind).toList();
    }

    /** A repair system subscribed to its registry exactly as {@code VoidcraftBootstrap} subscribes it. */
    private static final class Rig {

        private final ComponentRegistry registry;
        private final RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP);
        private final RepairSystem repairs;

        Rig() {
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            repairs = RepairFixtures.full(blocks, null, registry).repairs();
            registry.addCommitListener(repairs);
            repairs.onLifecycleTransition(new ShipLifecycleTransition(BEFORE, SHIP, ShipLifecycleState.DISCOVERED,
                    ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(1L)));
        }

        ComponentRecord register(BlockCell cell) {
            return registry.register(SHIP.ship(), PowerTypes.CONSUMER, new ComponentPlacement(cell,
                    new ModelVector(0, 1, 0)),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.CONSUMER, PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND,
                            PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true)),
                    ComponentCause.FIXTURE, new TickStamp(1L)).orElseThrow();
        }

        ComponentRecord current(ComponentRecord record) {
            return registry.get(record.key(), SHIP.ship()).orElseThrow();
        }

        void damage(ComponentRecord record, int health, ComponentOperatingState state) {
            registry.update(record.key(), SHIP.ship(), record.revision(), new ComponentHealth(health, 100), state,
                    record.extension(), ComponentCause.DAMAGE, new TickStamp(3L)).orElseThrow();
        }
    }
}
