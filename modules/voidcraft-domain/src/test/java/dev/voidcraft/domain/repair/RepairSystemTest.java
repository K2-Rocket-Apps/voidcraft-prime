package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTaskPersistEntry;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RepairSystemTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(1L), new ShipEpoch(1L));
    private static final ActorKey ACTOR = new ActorKey(1L);
    private static final BlockCell CELL = new BlockCell(4, 2, 7);

    @Test
    void rebuildsAblativeArmourOverItsSpentSlagButPreservesAnUnrelatedRefill() {
        BlockTypeId plate = new BlockTypeId("voidcraft", "ablative_plate");
        BlockTypeId slag = new BlockTypeId("voidcraft", "slag");
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, slag);
        var target = new RepairTarget.Block(CELL);
        RepairTaskId task = fixtures.repairs().report(SHIP, RepairKind.HULL_SEAL, target,
                plate, "damage:ablated", new TickStamp(1)).orElseThrow();
        var request = new RepairRequest(new RepairActionKey(ACTOR, 1), task, target);
        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(request, new TickStamp(2)).status());
        for (int t = 3; t <= 10; t++) {
            fixtures.repairs().advance(new TickStamp(t));
            fixtures.repairs().commit(new TickStamp(t));
        }
        assertEquals(plate, fixtures.blocks().typeAt(CELL));

        RepairFixtures occupied = RepairFixtures.hull(SHIP, CELL, new BlockTypeId("minecraft", "stone"));
        RepairTaskId replaced = occupied.repairs().report(SHIP, RepairKind.HULL_SEAL, target,
                plate, "damage:refilled", new TickStamp(1)).orElseThrow();
        assertEquals(RepairStatus.REFUSED, occupied.repairs().start(
                new RepairRequest(new RepairActionKey(ACTOR, 1), replaced, target), new TickStamp(2)).status());
    }

    /** What ran into the hole does not fill it: the plate is still owed, and goes in over the water. */
    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    void aFloodedHoleIsRepairedLikeAnEmptyOne(String filling) {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTarget target = new RepairTarget.Block(CELL);
        RepairTaskId task = fixtures.repairs().report(SHIP, RepairKind.HULL_SEAL, target, "damage:flooded",
                new TickStamp(1L)).orElseThrow();
        fixtures.blocks().place(CELL, new BlockTypeId("minecraft", filling));
        fixtures.repairs().onStructureChanged(new ShipStructureChange(SHIP, BlockRegion.of(CELL),
                StructureChangeKind.BLOCKS_MIXED, new TickStamp(1L), Optional.empty()));
        fixtures.repairs().settle(new TickStamp(1L));
        assertEquals(1, fixtures.repairs().tasks(SHIP).size(), filling + " is not a rebuild: the plate is still owed");

        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 1L), task, target);
        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(request, new TickStamp(2L)).status());
        for (long tick = 3L; tick <= 5L; tick++) {
            fixtures.repairs().advance(new TickStamp(tick));
        }
        fixtures.repairs().commit(new TickStamp(5L));
        assertEquals(RepairStatus.COMPLETED, fixtures.repairs().resultOf(request.key()).orElseThrow().status());
        assertEquals(new BlockTypeId("voidcraft", "hull_plating"), fixtures.blocks().typeAt(CELL));
    }

    /**
     * A chest, a fence or a torch in the hole lets the air out past it, so it is not the rebuilt plate: the plate is
     * still owed. It is never put in over somebody's block, and goes in once that block is gone.
     */
    @ParameterizedTest
    @ValueSource(strings = {"chest", "oak_fence", "torch"})
    void aBlockThatLetsAirPastIsNotTheRebuiltPlate(String leaky) {
        BlockTypeId stands = new BlockTypeId("minecraft", leaky);
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTarget target = new RepairTarget.Block(CELL);
        RepairTaskId task = fixtures.repairs().report(SHIP, RepairKind.HULL_SEAL, target, "damage:holed",
                new TickStamp(1L)).orElseThrow();
        putInto(fixtures, stands);
        assertEquals(1, fixtures.repairs().tasks(SHIP).size(), leaky + " closes nothing: the plate is still owed");
        assertEquals(RepairStatus.REFUSED, fixtures.repairs().start(
                new RepairRequest(new RepairActionKey(ACTOR, 1L), task, target), new TickStamp(2L)).status());
        assertEquals(stands, fixtures.blocks().typeAt(CELL), "somebody's block is not built over");

        putInto(fixtures, BlockTypeId.AIR);
        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(
                new RepairRequest(new RepairActionKey(ACTOR, 2L), task, target), new TickStamp(2L)).status());

        putInto(fixtures, new BlockTypeId("minecraft", "stone"));
        assertEquals(0, fixtures.repairs().tasks(SHIP).size(), "stone closes the hole: nothing is owed any more");
    }

    /** What stood there let air past itself, so whatever a crew puts back in its place is the rebuild. */
    @ParameterizedTest
    @ValueSource(strings = {"chest", "oak_fence", "stone"})
    void aLostChestIsRebuiltByWhateverIsPutInItsPlace(String put) {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        fixtures.repairs().report(SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(CELL),
                new BlockTypeId("minecraft", "chest"), "damage:chest", new TickStamp(1L)).orElseThrow();
        putInto(fixtures, new BlockTypeId("minecraft", put));
        assertEquals(0, fixtures.repairs().tasks(SHIP).size());
    }

    /** A chest that stood in a lost conduit's hole and burns there leaves the conduit owed, not a chest beside it. */
    @Test
    void whatIsLostInAHoleIsNotOwedBesideWhatStoodThereFirst() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        BlockTypeId conduit = new BlockTypeId("voidcraft", "power_conduit");
        RepairTaskId task = fixtures.repairs().report(SHIP, RepairKind.CONDUIT, new RepairTarget.Block(CELL),
                conduit, "damage:conduit", new TickStamp(1L)).orElseThrow();
        putInto(fixtures, new BlockTypeId("minecraft", "chest"));
        fixtures.blocks().place(CELL, BlockTypeId.AIR);
        fixtures.repairs().reportDestroyedBlocks(SHIP,
                java.util.Map.of(CELL, new BlockTypeId("minecraft", "chest")), "fire", new TickStamp(2L));
        assertEquals(java.util.List.of(task),
                fixtures.repairs().tasks(SHIP).stream().map(owed -> owed.id()).toList());
    }

    private static void putInto(RepairFixtures fixtures, BlockTypeId type) {
        fixtures.blocks().place(CELL, type);
        fixtures.repairs().onStructureChanged(new ShipStructureChange(SHIP, BlockRegion.of(CELL),
                StructureChangeKind.BLOCKS_MIXED, new TickStamp(1L), Optional.empty()));
        fixtures.repairs().settle(new TickStamp(1L));
    }

    /** A crew can run an emergency cable through a flooded cell, as they can through an empty one. */
    @ParameterizedTest
    @ValueSource(strings = {"water", "lava", "bubble_column", "fire", "soul_fire"})
    void anEmergencyCableGoesIntoAFloodedCell(String filling) {
        RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP);
        AtomicLong planIds = new AtomicLong(1L);
        EmergencyCableSystem cables =
                new EmergencyCableSystem(EmergencyCableTuning.defaults(), blocks, planIds::getAndIncrement);
        RepairFixtures fixtures = RepairFixtures.with(blocks, cables);
        blocks.place(CELL, new BlockTypeId("minecraft", filling));
        Optional<RepairStatus> started = fixtures.repairs().startEmergencyCable(new RepairActionKey(ACTOR, 1L), SHIP,
                CELL, "crew:cable", new TickStamp(2L)).map(result -> result.status());
        assertEquals(Optional.of(RepairStatus.STARTED), started);
    }

    @Test
    void hullRepairEscrowsOnceThenCompletesOnlyAfterItsConfiguredWorkAndP8Commit() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        java.util.List<RepairActionKey> completed = new java.util.ArrayList<>();
        fixtures.repairs().addCommitObserver((key, repaired, tick) -> completed.add(key));
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:42",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 1L), task, new RepairTarget.Block(CELL));

        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(request, new TickStamp(2L)).status());
        assertEquals(1, fixtures.inventory().reservationCount());
        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(request, new TickStamp(2L)).status());
        assertEquals(1, fixtures.inventory().reservationCount());

        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        assertTrue(fixtures.blocks().committed().isEmpty());
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(new BlockTypeId("voidcraft", "hull_plating"), fixtures.blocks().typeAt(CELL));
        assertEquals(1, fixtures.inventory().consumedCount());
        assertEquals(RepairStatus.COMPLETED, fixtures.repairs().resultOf(request.key()).orElseThrow().status());
        assertTrue(fixtures.repairs().tasks(SHIP).isEmpty());
        fixtures.repairs().commit(new TickStamp(6L));
        assertEquals(java.util.List.of(request.key()), completed, "committed repairs are observed exactly once");
    }

    @Test
    void interruptionRefundsEscrowAndAProtectionChangeRefusesThePhysicalCommit() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:43",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 2L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(2L));
        fixtures.access().interrupt();
        fixtures.repairs().advance(new TickStamp(3L));

        assertEquals(1, fixtures.inventory().refundCount());
        assertEquals(RepairStatus.INTERRUPTED, fixtures.repairs().resultOf(request.key()).orElseThrow().status());
        assertEquals(BlockTypeId.AIR, fixtures.blocks().typeAt(CELL));
    }

    @Test
    void blockRepairPreservesTheDamagedBlockTypeRatherThanDowngradingTheHull() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        BlockTypeId bulkhead = new BlockTypeId("voidcraft", "bulkhead_plating");
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                bulkhead,
                "damage:44",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 3L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(bulkhead, fixtures.blocks().typeAt(CELL));
    }

    @Test
    void coolantConduitRepairRestoresThePhysicalConduitAfterTheAuthoritativeCommit() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.COOLANT_PATH,
                new RepairTarget.Block(CELL),
                new BlockTypeId("voidcraft", "coolant_conduit"),
                "damage:coolant",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 4L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(new BlockTypeId("voidcraft", "coolant_conduit"), fixtures.blocks().typeAt(CELL));
        assertEquals(RepairStatus.COMPLETED, fixtures.repairs().resultOf(request.key()).orElseThrow().status());
    }

    @Test
    void concurrentRepairerCannotReserveOrCompleteTheSameTask() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:contention",
                new TickStamp(1L)).orElseThrow();
        RepairRequest first = new RepairRequest(new RepairActionKey(ACTOR, 5L), task, new RepairTarget.Block(CELL));
        RepairRequest second = new RepairRequest(
                new RepairActionKey(new ActorKey(2L), 1L), task, new RepairTarget.Block(CELL));

        assertEquals(RepairStatus.STARTED, fixtures.repairs().start(first, new TickStamp(2L)).status());
        assertEquals(RepairFaultCode.TASK_BUSY,
                fixtures.repairs().start(second, new TickStamp(2L)).fault().orElseThrow());
        assertEquals(1, fixtures.inventory().reservationCount());
    }

    @Test
    void staleTargetAtP8RefundsEscrowWithoutOverwritingTheNewPhysicalBlock() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:stale",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 6L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        BlockTypeId replacement = new BlockTypeId("voidcraft", "bulkhead_plating");
        fixtures.blocks().place(CELL, replacement);
        fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(replacement, fixtures.blocks().typeAt(CELL));
        assertEquals(1, fixtures.inventory().refundCount());
        assertEquals(RepairFaultCode.STALE_TARGET,
                fixtures.repairs().resultOf(request.key()).orElseThrow().fault().orElseThrow());
    }

    @Test
    void emergencyCableExpiryRemovesOnlyItsOwnPhysicalTemporaryConduit() {
        RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP, CELL, BlockTypeId.AIR);
        AtomicLong planIds = new AtomicLong(1L);
        EmergencyCableSystem cables = new EmergencyCableSystem(
                new EmergencyCableTuning(3, 2, 4, 1), blocks, planIds::getAndIncrement);

        blocks.place(CELL, PowerTypes.EMERGENCY_CABLE_BLOCK);
        assertTrue(cables.install(SHIP, CELL, new TickStamp(1L)));
        assertTrue(cables.maintain(SHIP, CELL, new TickStamp(2L)));
        assertEquals(0, cables.expire(new TickStamp(5L)));
        assertEquals(1, cables.expire(new TickStamp(7L)));

        assertEquals(BlockTypeId.AIR, blocks.typeAt(CELL));
        assertTrue(cables.snapshot(SHIP.ship()).isEmpty());
    }

    @Test
    void emergencyCableQuotaRefusalLeavesTheTargetCellUntouchedAndRefundsItsEscrow() {
        RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP, CELL, BlockTypeId.AIR);
        AtomicLong planIds = new AtomicLong(1L);
        EmergencyCableSystem cables = new EmergencyCableSystem(
                new EmergencyCableTuning(20, 1, 1, 1), blocks, planIds::getAndIncrement);
        BlockCell occupied = new BlockCell(5, 2, 7);
        RepairFixtures fixtures = RepairFixtures.with(blocks, cables, planIds::getAndIncrement);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.EMERGENCY_CABLE,
                new RepairTarget.Block(CELL),
                "repair:emergency-cable",
                new TickStamp(2L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 4L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(3L));
        blocks.place(occupied, PowerTypes.EMERGENCY_CABLE_BLOCK);
        assertTrue(cables.install(SHIP, occupied, new TickStamp(3L)));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().advance(new TickStamp(6L));
        fixtures.repairs().commit(new TickStamp(6L));

        assertEquals(BlockTypeId.AIR, blocks.typeAt(CELL));
        assertEquals(1, fixtures.inventory().refundCount());
    }

    @Test
    void emergencyCablePersistsItsRemainingLifetimeAcrossRestartInsteadOfItsOldServerTick() {
        RepairFixtures.TestBlocks beforeRestart = new RepairFixtures.TestBlocks(SHIP, CELL, BlockTypeId.AIR);
        AtomicLong firstPlanIds = new AtomicLong(1L);
        EmergencyCableSystem first = new EmergencyCableSystem(
                EmergencyCableTuning.defaults(), beforeRestart, firstPlanIds::getAndIncrement);
        beforeRestart.place(CELL, PowerTypes.EMERGENCY_CABLE_BLOCK);
        assertTrue(first.install(SHIP, CELL, new TickStamp(10L)));

        var snapshot = first.snapshotDirty(new TickStamp(20L));
        assertEquals(1, snapshot.size());
        assertEquals(1_190L, snapshot.get(0).cables().get(0).remainingTicks());

        RepairFixtures.TestBlocks afterRestart = new RepairFixtures.TestBlocks(
                SHIP, CELL, PowerTypes.EMERGENCY_CABLE_BLOCK);
        AtomicLong restoredPlanIds = new AtomicLong(1L);
        EmergencyCableSystem restored = new EmergencyCableSystem(
                EmergencyCableTuning.defaults(), afterRestart, restoredPlanIds::getAndIncrement);
        restored.installSnapshot(SHIP, snapshot.get(0).cables(), new TickStamp(5L));

        assertEquals(1_195L, restored.snapshot(SHIP.ship()).get(0).expiresAtTick());
    }

    @Test
    void repairAndCableExpiryShareOneServerWideBlockPlanIdentitySource() {
        RepairFixtures.TestBlocks blocks = new RepairFixtures.TestBlocks(SHIP, CELL, BlockTypeId.AIR);
        AtomicLong planIds = new AtomicLong(100L);
        EmergencyCableSystem cables = new EmergencyCableSystem(
                new EmergencyCableTuning(1, 2, 4, 1), blocks, planIds::getAndIncrement);
        RepairFixtures fixtures = RepairFixtures.with(blocks, cables, planIds::getAndIncrement);
        RepairTaskId task = fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:plan-identity",
                new TickStamp(1L)).orElseThrow();
        RepairRequest request = new RepairRequest(new RepairActionKey(ACTOR, 7L), task, new RepairTarget.Block(CELL));

        fixtures.repairs().start(request, new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));
        BlockCell cableCell = new BlockCell(5, 2, 7);
        blocks.place(cableCell, PowerTypes.EMERGENCY_CABLE_BLOCK);
        assertTrue(cables.install(SHIP, cableCell, new TickStamp(5L)));
        assertEquals(1, cables.expire(new TickStamp(6L)));

        assertEquals(2, fixtures.blocks().committed().size());
        assertEquals(100L, fixtures.blocks().committed().get(0).plan().value());
        assertEquals(101L, fixtures.blocks().committed().get(1).plan().value());
    }

    @Test
    void unfinishedRepairTasksPersistAcrossRestartWithTheirOriginalIdentityAndTarget() {
        RepairFixtures beforeRestart = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairTaskId task = beforeRestart.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:restart",
                new TickStamp(1L)).orElseThrow();

        var snapshot = beforeRestart.repairs().snapshotDirty();
        assertEquals(1, snapshot.size());
        RepairFixtures afterRestart = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        afterRestart.repairs().installSnapshot(SHIP, snapshot.get(0));

        RepairTaskId restored = afterRestart.repairs().tasks(SHIP).get(0).id();
        assertEquals(task, restored);
        assertEquals(new RepairTarget.Block(CELL), afterRestart.repairs().tasks(SHIP).get(0).target());
    }

    @Test
    void restoredTaskKeepsItsIssuedRecipeWhenTuningChangesBeforeRestart() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        RepairRecipe issued = new RepairRecipe(
                RepairKind.HULL_SEAL,
                new RepairToolId("voidcraft", "legacy_hull_kit"),
                new RepairMaterial(new BlockTypeId("voidcraft", "legacy_plate"), 2),
                9,
                new BlockTypeId("voidcraft", "legacy_hull_plating"));
        RepairShipSnapshot snapshot = new RepairShipSnapshot(
                SHIP.ship(),
                1L,
                java.util.List.of(new RepairTaskPersistEntry(
                        new RepairTaskId(7L),
                        RepairKind.HULL_SEAL,
                        new RepairTarget.Block(CELL),
                        issued,
                        new BlockTypeId("voidcraft", "hull_plating"),
                        "damage:legacy-recipe")));

        fixtures.repairs().installSnapshot(SHIP, snapshot);

        assertEquals(issued, fixtures.repairs().tasks(SHIP).get(0).recipe());
    }

    @Test
    void outstandingTasksRebindToEachNewShipHandleInsteadOfKeepingAStaleEpoch() {
        RepairFixtures fixtures = RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR);
        fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:rebind",
                new TickStamp(1L)).orElseThrow();
        ShipHandle quiescing = new ShipHandle(SHIP.ship(), new ShipEpoch(SHIP.epoch().value() + 1L));

        fixtures.repairs().onLifecycleTransition(new ShipLifecycleTransition(
                SHIP,
                quiescing,
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(2L)));

        assertEquals(quiescing, fixtures.repairs().tasks(quiescing).get(0).ship());
    }
}
