package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.Test;

class VsShipRecordTest {

    @Test
    void newlyOccupiedColumnsAreTicketedEvenWhenTheHullChunkCountDidNotChange() {
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0L));
        record.transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
        var same = new ShipPhysicsResidency.ChunkRect(-2, 0, 1, 20);
        record.beginResidency(1);
        assertTrue(record.newShipyardColumn(-100, 0));
        assertTrue(record.newShipyardColumn(-101, 0));
        record.worldFootprint(same);
        record.beginResidency(2);
        assertFalse(record.newShipyardColumn(-101, 0));
        assertTrue(record.newShipyardColumn(-100, 1));
        assertEquals(same, record.worldFootprint());
        record.beginResidency(3);
        assertFalse(record.newShipyardColumn(-100, 1));
        assertTrue(record.newShipyardColumn(-100, 0));
        record.beginResidency(100);
        assertTrue(record.newShipyardColumn(-100, 0));
        assertTrue(record.worldFootprint() == null);
        record.worldFootprint(same);
        record.observeDimension(new DimensionKey("voidcraft", "space"), new TickStamp(101));
        record.beginResidency(101);
        assertTrue(record.newShipyardColumn(-100, 0));
        assertTrue(record.worldFootprint() == null);
    }

    @Test
    void removalHistoryRequiresACaptureBeforeOneUninterruptedCut() {
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0L));
        var cells = List.of(new BlockCell(1, 2, 3));
        long start = record.collisionMotionGeneration().get();
        record.collisionEdit(false, true, start, 40, cells);
        assertEquals(cells, record.removedFullCells(start, 39));
        assertTrue(record.removedFullCells(start, 40).isEmpty());
        assertTrue(record.removedFullCells(start, 41).isEmpty());
        record.collisionEdit(false, true, start + 1, 50, cells);
        assertTrue(record.removedFullCells(start, 39).isEmpty());
        record.collisionMotionGeneration().incrementAndGet();
        assertTrue(record.removedFullCells(start + 1, 49).isEmpty());
        record.collisionEdit(false, true, start + 2, 60, cells);
        assertTrue(record.removedFullCells(start + 3, 59).isEmpty());
    }

    @Test
    void aMixedPlanStillInvalidatesEarlierSamplesRegardlessOfMutationOrder() {
        var field = HullFieldTypes.BREACH_FIELD_BLOCK;
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0L));
        long start = record.collisionMotionGeneration().get();
        for (boolean first : new boolean[] {true, false}) {
            boolean phases = VsShipRecord.fieldPhase(field, first);
            phases &= VsShipRecord.fieldPhase(field, !first);
            record.collisionEdit(phases, false);
        }
        assertEquals(start + 2, record.collisionMotionGeneration().get());
        assertFalse(record.onlyHullRemovalsSince(start));
    }

    @Test
    void changingAFieldPhasePreservesThePhysicalSampleAndThePrecedingRemoval() {
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0L));
        var generation = record.collisionMotionGeneration();
        long start = generation.get();
        record.collisionEdit(false, true);
        var field = HullFieldTypes.BREACH_FIELD_BLOCK;
        record.collisionEdit(VsShipRecord.fieldPhase(field, true), false);
        assertEquals(start + 1, generation.get(), "the same non-solid field still has the same mass");
        assertTrue(record.onlyHullRemovalsSince(start));
        // Actually adding a field changes mass, even when its contact shape is empty.
        record.collisionEdit(VsShipRecord.fieldPhase(field, false), false);
        assertEquals(start + 2, generation.get());
        assertFalse(record.onlyHullRemovalsSince(start));
        assertFalse(VsShipRecord.fieldPhase(new BlockTypeId("voidcraft", "hull_plate"), true));
        assertFalse(VsShipRecord.fieldPhase(new BlockTypeId("other", "breach_field"), true));
    }

    @Test
    void onlyConsecutiveConfirmedRemovalsInThisIncarnationCanExplainAStaleFrame() {
        var record = new VsShipRecord(new ShipKey(1L), 7L, new DimensionKey("minecraft", "overworld"),
                2, new TickStamp(0L));
        var generation = record.collisionMotionGeneration();
        long start = generation.get();
        assertFalse(record.onlyHullRemovalsSince(start));
        record.recordHullRemoval(generation.incrementAndGet());
        record.recordHullRemoval(generation.incrementAndGet());
        assertTrue(record.onlyHullRemovalsSince(start));
        assertTrue(record.onlyHullRemovalsSince(start + 1));
        assertFalse(record.onlyHullRemovalsSince(start + 2));
        assertFalse(record.onlyHullRemovalsSince(0));
        long teleport = generation.incrementAndGet();
        assertFalse(record.onlyHullRemovalsSince(start));
        record.recordHullRemoval(generation.incrementAndGet());
        assertFalse(record.onlyHullRemovalsSince(start));
        assertTrue(record.onlyHullRemovalsSince(teleport));
        record.transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
        assertFalse(record.onlyHullRemovalsSince(teleport));
    }

    @Test
    void aNewRecordStartsUntrackedSoTheAdapterMustPublishDiscovery() {
        VsShipRecord record = new VsShipRecord(
                new ShipKey(1L),
                7L,
                new DimensionKey("minecraft", "overworld"),
                2,
                new TickStamp(0L));

        assertEquals(ShipLifecycleState.UNTRACKED, record.state());
        assertEquals(ShipEpoch.INITIAL, record.handle().epoch());
    }
}
