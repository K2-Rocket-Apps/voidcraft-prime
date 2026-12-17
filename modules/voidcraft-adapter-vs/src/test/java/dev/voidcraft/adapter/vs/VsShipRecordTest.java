package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.Test;

class VsShipRecordTest {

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
